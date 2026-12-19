/*
 * NyxwarePayload.dll
 *
 * Native half of the memory-only nyxware loader.
 *
 * DllMain starts a worker that attaches to the already running Minecraft JVM,
 * resolves net.minecraft.launchwrapper.Launch.classLoader, defines every
 * payload class directly into that LaunchClassLoader with JNI DefineClass,
 * registers NativeBridge's native methods, calls ClientBootstrap.init() and
 * then waits for ClientBootstrap.selfDestruct() to signal this DLL.
 *
 * No jar, class file or asset file is written to disk at runtime.  The class
 * bytes live in nyxware_classes.hpp, XOR-encoded, and are decoded into
 * heap buffers that stay alive until the payload is unloaded.
 */

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif

#include <windows.h>
#include <jni.h>

#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "nyxware_classes.hpp"

/* ------------------------------------------------------------------------- */
/* Logging                                                                   */
/* ------------------------------------------------------------------------- */

static HMODULE g_module = NULL;
static char g_log_path[MAX_PATH];
static CRITICAL_SECTION g_log_lock;

static void log_message(const char *level, const char *format, ...) {
    char message[2048];
    char line[2304];
    SYSTEMTIME now;
    va_list arguments;
    FILE *file;

    message[0] = '\0';
    va_start(arguments, format);
    vsnprintf(message, sizeof(message), format, arguments);
    va_end(arguments);
    message[sizeof(message) - 1] = '\0';

    GetLocalTime(&now);
    snprintf(line, sizeof(line),
            "[%04u-%02u-%02u %02u:%02u:%02u.%03u][%s] %s\n",
            (unsigned)now.wYear, (unsigned)now.wMonth, (unsigned)now.wDay,
            (unsigned)now.wHour, (unsigned)now.wMinute, (unsigned)now.wSecond,
            (unsigned)now.wMilliseconds, level, message);
    line[sizeof(line) - 1] = '\0';

    OutputDebugStringA(line);

    if (g_log_path[0] == '\0') {
        return;
    }
    EnterCriticalSection(&g_log_lock);
    file = fopen(g_log_path, "a");
    if (file != NULL) {
        fputs(line, file);
        fclose(file);
    }
    LeaveCriticalSection(&g_log_lock);
}

static const char *throwable_text(JNIEnv *env, jthrowable throwable,
        char *buffer, size_t capacity) {
    jclass throwable_class;
    jmethodID to_string;
    jstring text;
    const char *characters;
    size_t copied;

    buffer[0] = '\0';
    throwable_class = env->FindClass("java/lang/Throwable");
    if (throwable_class == NULL) {
        env->ExceptionClear();
        return buffer;
    }
    to_string = env->GetMethodID(throwable_class, "toString",
            "()Ljava/lang/String;");
    if (to_string == NULL) {
        env->ExceptionClear();
        env->DeleteLocalRef(throwable_class);
        return buffer;
    }
    text = (jstring)env->CallObjectMethod(throwable, to_string);
    if (text == NULL || env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(throwable_class);
        return buffer;
    }
    characters = env->GetStringUTFChars(text, NULL);
    if (characters != NULL) {
        copied = strlen(characters);
        if (copied >= capacity) {
            copied = capacity - 1;
        }
        memcpy(buffer, characters, copied);
        buffer[copied] = '\0';
        env->ReleaseStringUTFChars(text, characters);
    }
    env->DeleteLocalRef(text);
    env->DeleteLocalRef(throwable_class);
    return buffer;
}

static void log_pending_exception(JNIEnv *env, const char *context) {
    jthrowable throwable;
    char text[1024];

    if (env == NULL || !env->ExceptionCheck()) {
        log_message("ERROR", "%s (no Java exception pending)", context);
        return;
    }
    throwable = env->ExceptionOccurred();
    env->ExceptionClear();
    log_message("ERROR", "%s: %s", context,
            throwable_text(env, throwable, text, sizeof(text)));
    env->DeleteLocalRef(throwable);
}

/* ------------------------------------------------------------------------- */
/* JNI helpers                                                               */
/* ------------------------------------------------------------------------- */

/* Calls ClassLoader.loadClass on an explicit loader.  The name must be the
 * binary name (dots), not the internal name (slashes). */
static jclass load_class(JNIEnv *env, jobject loader, const char *binary_name) {
    jclass loader_class;
    jmethodID load_class_method;
    jstring name;
    jclass result;

    loader_class = env->FindClass("java/lang/ClassLoader");
    if (loader_class == NULL) {
        return NULL;
    }
    load_class_method = env->GetMethodID(loader_class, "loadClass",
            "(Ljava/lang/String;)Ljava/lang/Class;");
    if (load_class_method == NULL) {
        env->DeleteLocalRef(loader_class);
        return NULL;
    }
    name = env->NewStringUTF(binary_name);
    if (name == NULL) {
        env->DeleteLocalRef(loader_class);
        return NULL;
    }
    result = (jclass)env->CallObjectMethod(loader, load_class_method, name);
    env->DeleteLocalRef(name);
    env->DeleteLocalRef(loader_class);
    return result;
}

/* Same as load_class but clears ClassNotFoundException so it can be used as
 * an existence probe. */
static jclass find_loaded_class(JNIEnv *env, jobject loader,
        const char *binary_name) {
    jclass result = load_class(env, loader, binary_name);
    if (result == NULL && env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    return result;
}

static int set_thread_context_loader(JNIEnv *env, jobject loader) {
    jclass thread_class;
    jmethodID current_thread;
    jmethodID set_context;
    jobject thread;

    thread_class = env->FindClass("java/lang/Thread");
    if (thread_class == NULL) {
        return 0;
    }
    current_thread = env->GetStaticMethodID(thread_class, "currentThread",
            "()Ljava/lang/Thread;");
    set_context = env->GetMethodID(thread_class, "setContextClassLoader",
            "(Ljava/lang/ClassLoader;)V");
    if (current_thread == NULL || set_context == NULL) {
        env->DeleteLocalRef(thread_class);
        return 0;
    }
    thread = env->CallStaticObjectMethod(thread_class, current_thread);
    if (thread == NULL) {
        env->DeleteLocalRef(thread_class);
        return 0;
    }
    env->CallVoidMethod(thread, set_context, loader);
    env->DeleteLocalRef(thread);
    env->DeleteLocalRef(thread_class);
    return env->ExceptionCheck() ? 0 : 1;
}

/* ------------------------------------------------------------------------- */
/* Native bridge                                                             */
/* ------------------------------------------------------------------------- */

static HANDLE g_unload_event = NULL;
static volatile LONG g_unload_requested = 0;
static jclass g_bridge_class = NULL; /* global reference */

static void JNICALL native_signal_unload(JNIEnv *env, jclass bridge) {
    (void)env;
    (void)bridge;
    InterlockedExchange(&g_unload_requested, 1);
    log_message("INFO", "self-destruct signalled from Java");
    if (g_unload_event != NULL) {
        SetEvent(g_unload_event);
    }
}

static jboolean JNICALL native_is_loaded(JNIEnv *env, jclass bridge) {
    (void)env;
    (void)bridge;
    return g_unload_requested == 0 ? JNI_TRUE : JNI_FALSE;
}

/* Defined after the loader is resolved so it can load the class through
 * LaunchClassLoader rather than the system loader. */
static int install_native_bridge(JNIEnv *env, jobject loader) {
    JNINativeMethod methods[2];
    jclass bridge;
    jclass global;
    jint result;

    bridge = find_loaded_class(env, loader, "xyz.nyxware.inject.NativeBridge");
    if (bridge == NULL) {
        log_message("ERROR", "NativeBridge class is not defined");
        return 0;
    }

    methods[0].name = (char *)"signalUnload";
    methods[0].signature = (char *)"()V";
    methods[0].fnPtr = (void *)native_signal_unload;
    methods[1].name = (char *)"isLoaded";
    methods[1].signature = (char *)"()Z";
    methods[1].fnPtr = (void *)native_is_loaded;

    result = env->RegisterNatives(bridge, methods, 2);
    if (result != JNI_OK) {
        log_pending_exception(env, "RegisterNatives NativeBridge");
        env->DeleteLocalRef(bridge);
        return 0;
    }

    global = (jclass)env->NewGlobalRef(bridge);
    env->DeleteLocalRef(bridge);
    if (global == NULL) {
        log_pending_exception(env, "NewGlobalRef NativeBridge");
        return 0;
    }
    g_bridge_class = global;
    log_message("INFO", "NativeBridge.signalUnload/isLoaded registered");
    return 1;
}

static void uninstall_native_bridge(JNIEnv *env) {
    if (env == NULL || g_bridge_class == NULL) {
        return;
    }
    if (env->UnregisterNatives(g_bridge_class) != JNI_OK) {
        log_pending_exception(env, "UnregisterNatives NativeBridge");
        env->ExceptionClear();
    }
    env->DeleteGlobalRef(g_bridge_class);
    g_bridge_class = NULL;
}

/* ------------------------------------------------------------------------- */
/* Payload definition                                                        */
/* ------------------------------------------------------------------------- */

typedef struct RetainedClass {
    unsigned char *bytes;
} RetainedClass;

static RetainedClass *g_retained = NULL;
static jint g_retained_count = 0;

static void free_retained_classes(void) {
    jint index;
    if (g_retained == NULL) {
        return;
    }
    for (index = 0; index < g_retained_count; index++) {
        if (g_retained[index].bytes != NULL) {
            free(g_retained[index].bytes);
            g_retained[index].bytes = NULL;
        }
    }
    free(g_retained);
    g_retained = NULL;
    g_retained_count = 0;
}

/*
 * Defines every payload class into LaunchClassLoader.
 *
 * JNI DefineClass expects the internal name with slashes ("demo/Demo"), and
 * records LaunchClassLoader as the defining loader, so later
 * Class.forName(name, true, Launch.classLoader) calls find the classes
 * without ever consulting a jar on disk.
 */
/* "xyz/nyxware/Foo$Bar" -> "xyz.nyxware.Foo$Bar" */
static void internal_to_binary(const char *internal, char *output,
        size_t capacity) {
    size_t index;
    if (capacity == 0) {
        return;
    }
    for (index = 0; internal[index] != '\0' && index + 1 < capacity; index++) {
        output[index] = internal[index] == '/' ? '.' : internal[index];
    }
    output[index] = '\0';
}

static int define_payload(JNIEnv *env, jobject loader) {
    unsigned int index;
    unsigned int failures = 0;

    g_retained = (RetainedClass *)calloc(kPayloadClassCount, sizeof(RetainedClass));
    if (g_retained == NULL) {
        log_message("ERROR", "out of memory for payload buffers");
        return 0;
    }
    g_retained_count = (jint)kPayloadClassCount;

    log_message("INFO", "defining %u payload classes into LaunchClassLoader",
            (unsigned)kPayloadClassCount);
    for (index = 0; index < kPayloadClassCount; index++) {
        const NyxwarePayloadClass *entry = &kPayloadClasses[index];
        unsigned char *buffer;
        unsigned int offset;
        jclass defined;

        if (entry->length == 0) {
            log_message("ERROR", "payload class %s has no bytecode", entry->name);
            failures++;
            break;
        }
        buffer = (unsigned char *)malloc(entry->length);
        if (buffer == NULL) {
            log_message("ERROR", "out of memory decoding %s", entry->name);
            failures++;
            break;
        }
        for (offset = 0; offset < entry->length; offset++) {
            buffer[offset] = (unsigned char)(entry->data[offset] ^ entry->key);
        }
        g_retained[index].bytes = buffer;

        defined = env->DefineClass(entry->name, loader,
                (const jbyte *)buffer, (jint)entry->length);
        if (defined == NULL) {
            /* A previous, partially completed injection may already have
             * defined this class.  Reuse it instead of aborting the retry. */
            jthrowable throwable;
            char error[1024];
            char binary_name[512];
            jclass already;

            throwable = env->ExceptionOccurred();
            env->ExceptionClear();
            if (throwable != NULL) {
                throwable_text(env, throwable, error, sizeof(error));
                env->DeleteLocalRef(throwable);
            } else {
                strcpy(error, "unknown link error");
            }
            internal_to_binary(entry->name, binary_name, sizeof(binary_name));
            already = find_loaded_class(env, loader, binary_name);
            if (already != NULL) {
                env->DeleteLocalRef(already);
                free(buffer);
                g_retained[index].bytes = NULL;
                continue;
            }
            log_message("ERROR", "DefineClass %s failed: %s", entry->name, error);
            failures++;
            break;
        }
        env->DeleteLocalRef(defined);

        if ((index + 1) % 100 == 0 || index + 1 == kPayloadClassCount) {
            log_message("INFO", "defined %u/%u classes", index + 1,
                    (unsigned)kPayloadClassCount);
        }
    }

    if (failures != 0) {
        log_message("ERROR", "payload definition failed after %u classes", index);
        free_retained_classes();
        return 0;
    }
    log_message("INFO", "all %u payload classes defined", (unsigned)kPayloadClassCount);
    return 1;
}

/* ------------------------------------------------------------------------- */
/* Worker                                                                    */
/* ------------------------------------------------------------------------- */

static HMODULE wait_for_jvm(void) {
    int attempt;
    for (attempt = 0; attempt < 1200; attempt++) {
        HMODULE jvm = GetModuleHandleW(L"jvm.dll");
        if (jvm != NULL) {
            return jvm;
        }
        Sleep(50);
    }
    return NULL;
}

typedef jint (JNICALL *GetCreatedJavaVMsFn)(JavaVM **, jsize, jsize *);

static int attach_to_jvm(JavaVM **out_vm, JNIEnv **out_env) {
    HMODULE jvm_module;
    GetCreatedJavaVMsFn get_vms;
    JavaVM *vm = NULL;
    JNIEnv *env = NULL;
    jsize count = 0;
    int attempt;

    jvm_module = wait_for_jvm();
    if (jvm_module == NULL) {
        log_message("ERROR", "jvm.dll was not found in the target process");
        return 0;
    }
    {
        FARPROC raw = GetProcAddress(jvm_module, "JNI_GetCreatedJavaVMs");
        get_vms = NULL;
        memcpy(&get_vms, &raw, sizeof(get_vms));
    }
    if (get_vms == NULL) {
        log_message("ERROR", "JNI_GetCreatedJavaVMs export is unavailable");
        return 0;
    }

    for (attempt = 0; attempt < 1200; attempt++) {
        vm = NULL;
        count = 0;
        if (get_vms(&vm, 1, &count) == JNI_OK && vm != NULL && count >= 1) {
            break;
        }
        Sleep(50);
    }
    if (vm == NULL || count < 1) {
        log_message("ERROR", "JNI_GetCreatedJavaVMs returned no VM");
        return 0;
    }

    if (vm->AttachCurrentThreadAsDaemon((void **)&env, NULL) != JNI_OK
            || env == NULL) {
        if (vm->AttachCurrentThread((void **)&env, NULL) != JNI_OK
                || env == NULL) {
            log_message("ERROR", "AttachCurrentThread failed");
            return 0;
        }
    }

    *out_vm = vm;
    *out_env = env;
    log_message("INFO", "attached to JVM (%p)", (void *)vm);
    return 1;
}

static jobject read_launch_loader(JNIEnv *env) {
    jclass launch;
    jfieldID field;
    jobject loader;

    launch = env->FindClass("net/minecraft/launchwrapper/Launch");
    if (launch == NULL) {
        env->ExceptionClear();
        /* Attached threads normally resolve through the system loader, but
         * some launchers install a context loader without Launch on it. */
        {
            jclass loader_class = env->FindClass("java/lang/ClassLoader");
            jmethodID get_system = loader_class == NULL ? NULL
                    : env->GetStaticMethodID(loader_class, "getSystemClassLoader",
                            "()Ljava/lang/ClassLoader;");
            jobject system = get_system == NULL ? NULL
                    : env->CallStaticObjectMethod(loader_class, get_system);
            if (system != NULL) {
                launch = load_class(env, system, "net.minecraft.launchwrapper.Launch");
                env->DeleteLocalRef(system);
            }
            if (loader_class != NULL) {
                env->DeleteLocalRef(loader_class);
            }
        }
    }
    if (launch == NULL) {
        env->ExceptionClear();
        return NULL;
    }
    field = env->GetStaticFieldID(launch, "classLoader",
            "Lnet/minecraft/launchwrapper/LaunchClassLoader;");
    if (field == NULL) {
        env->ExceptionClear();
        env->DeleteLocalRef(launch);
        return NULL;
    }
    loader = env->GetStaticObjectField(launch, field);
    env->DeleteLocalRef(launch);
    return loader;
}

/* Forge only assigns Launch.classLoader after launchwrapper has started, so
 * an early injection waits for the field instead of failing immediately. */
static jobject resolve_launch_loader(JNIEnv *env) {
    jobject loader;
    int attempt;

    for (attempt = 0; attempt < 600; attempt++) {
        loader = read_launch_loader(env);
        if (loader != NULL) {
            return loader;
        }
        if (g_unload_requested) {
            return NULL;
        }
        if (attempt == 0) {
            log_message("INFO", "waiting for Launch.classLoader to become available");
        }
        Sleep(100);
    }
    log_message("ERROR",
            "net.minecraft.launchwrapper.Launch.classLoader did not become available");
    return NULL;
}

static DWORD WINAPI worker_thread(LPVOID parameter) {
    JavaVM *vm = NULL;
    JNIEnv *env = NULL;
    jobject loader = NULL;
    jclass bootstrap = NULL;
    jclass existing = NULL;
    jmethodID init_method;
    int attached = 0;
    int initialized = 0;
    const char *stage = "attach";
    DWORD exit_code = 1;

    (void)parameter;
    /* Let the injector's LoadLibraryW call return before we can fail and
     * unload this module. */
    Sleep(400);

    log_message("INFO", "NyxwarePayload worker starting (module=%p)",
            (void *)g_module);

    if (!attach_to_jvm(&vm, &env)) {
        goto cleanup;
    }
    attached = 1;
    stage = "launch-loader";

    loader = resolve_launch_loader(env);
    if (loader == NULL) {
        goto cleanup;
    }
    stage = "context-classloader";
    if (!set_thread_context_loader(env, loader)) {
        log_pending_exception(env, "set thread context class loader");
        goto cleanup;
    }
    log_message("INFO", "Launch.classLoader resolved; context loader installed");

    existing = find_loaded_class(env, loader,
            "xyz.nyxware.inject.ClientBootstrap");
    if (existing != NULL) {
        env->DeleteLocalRef(existing);
        existing = NULL;
        log_message("INFO", "payload classes already defined; reusing them");
    } else {
        stage = "define-payload";
        if (!define_payload(env, loader)) {
            goto cleanup;
        }
    }

    stage = "native-bridge";
    if (!install_native_bridge(env, loader)) {
        goto cleanup;
    }

    stage = "bootstrap-init";
    bootstrap = load_class(env, loader, "xyz.nyxware.inject.ClientBootstrap");
    if (bootstrap == NULL) {
        log_pending_exception(env, "load ClientBootstrap");
        goto cleanup;
    }
    init_method = env->GetStaticMethodID(bootstrap, "init", "()V");
    if (init_method == NULL) {
        log_pending_exception(env, "resolve ClientBootstrap.init");
        goto cleanup;
    }

    log_message("INFO", "calling ClientBootstrap.init()");
    env->CallStaticVoidMethod(bootstrap, init_method);
    if (env->ExceptionCheck()) {
        log_pending_exception(env, "ClientBootstrap.init");
        goto cleanup;
    }
    initialized = 1;
    stage = "active";
    log_message("INFO", "ClientBootstrap.init() returned; payload is active");

    WaitForSingleObject(g_unload_event, INFINITE);
    log_message("INFO", "unload event received; letting Java finish cleanup");
    Sleep(1500);
    exit_code = 0;

cleanup:
    if (!initialized) {
        log_message("ERROR", "payload bootstrap failed (stage: %s)", stage);
    }
    if (env != NULL && bootstrap != NULL) {
        env->DeleteLocalRef(bootstrap);
        bootstrap = NULL;
    }
    uninstall_native_bridge(env);
    if (env != NULL && loader != NULL) {
        env->DeleteLocalRef(loader);
        loader = NULL;
    }
    if (attached) {
        vm->DetachCurrentThread();
        attached = 0;
    }
    free_retained_classes();
    if (g_unload_event != NULL) {
        CloseHandle(g_unload_event);
        g_unload_event = NULL;
    }
    log_message(initialized ? "INFO" : "ERROR",
            "worker exiting (%lu); %s", (unsigned long)exit_code,
            initialized ? "unloading NyxwarePayload.dll"
                    : "unloading after bootstrap failure");

    /* Registered natives have been unregistered above, so no Java code can
     * call back into this module after it disappears. */
    FreeLibraryAndExitThread(g_module, exit_code);
    return exit_code;
}

/* ------------------------------------------------------------------------- */
/* DLL entry point                                                           */
/* ------------------------------------------------------------------------- */

BOOL APIENTRY DllMain(HINSTANCE instance, DWORD reason, LPVOID reserved) {
    HANDLE thread;
    DWORD length;
    char *separator;

    (void)reserved;
    if (reason == DLL_PROCESS_ATTACH) {
        g_module = (HMODULE)instance;
        DisableThreadLibraryCalls(instance);
        InitializeCriticalSection(&g_log_lock);

        g_log_path[0] = '\0';
        length = GetModuleFileNameA(instance, g_log_path, (DWORD)sizeof(g_log_path));
        if (length > 0 && length < sizeof(g_log_path)) {
            separator = strrchr(g_log_path, '\\');
            if (separator != NULL) {
                separator[1] = '\0';
                if (strlen(g_log_path) + strlen("NyxwarePayload.log") + 1
                        < sizeof(g_log_path)) {
                    strcat(g_log_path, "NyxwarePayload.log");
                } else {
                    g_log_path[0] = '\0';
                }
            } else {
                g_log_path[0] = '\0';
            }
        } else {
            g_log_path[0] = '\0';
        }

        g_unload_event = CreateEventW(NULL, TRUE, FALSE, NULL);
        if (g_unload_event == NULL) {
            return FALSE;
        }
        thread = CreateThread(NULL, 0, worker_thread, instance, 0, NULL);
        if (thread == NULL) {
            CloseHandle(g_unload_event);
            g_unload_event = NULL;
            return FALSE;
        }
        CloseHandle(thread);
    }
    return TRUE;
}
