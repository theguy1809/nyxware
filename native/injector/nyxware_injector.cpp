/*
 * Nyxware Injector (x64)
 *
 * Two stages:
 *   1. A fast boot console that streams real diagnostic lines with per-step
 *      timings while the DLL is located, verified, mapped and confirmed.
 *   2. A dark, borderless Win32/GDI+ window that shows the target, the
 *      payload state and the raw log, with Inject / Re-Inject at hand.
 *
 * The console is hidden only after a successful injection.  On failure it
 * stays open so the error is readable.
 */

#include <windows.h>
#include <tlhelp32.h>
#include <dwmapi.h>
#include <objidl.h>
#include <gdiplus.h>
#include <conio.h>

#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>
#include <math.h>

#include <algorithm>
#include <cwctype>
#include <string>
#include <vector>

#include "../payload/nyxware_meta.h"

/* ------------------------------------------------------------------------- */
/* Small helpers                                                             */
/* ------------------------------------------------------------------------- */

typedef LONG (NTAPI *NtQueryInformationProcessFn)(HANDLE, ULONG, PVOID, ULONG,
        PULONG);

typedef struct LocalProcessBasicInformation {
    PVOID Reserved1;
    PVOID PebBaseAddress;
    PVOID Reserved2[2];
    ULONG_PTR UniqueProcessId;
    PVOID Reserved3;
} LocalProcessBasicInformation;

typedef struct LocalUnicodeString {
    USHORT Length;
    USHORT MaximumLength;
    PWSTR Buffer;
} LocalUnicodeString;

/* Resolve an export into a typed pointer without a cast-function-type
 * warning, which -Wall -Wextra reports on plain FARPROC casts. */
template <typename T>
static T resolve_export(HMODULE module, const char *name) {
    FARPROC raw = module == NULL ? NULL : GetProcAddress(module, name);
    T typed = NULL;
    if (sizeof(typed) != sizeof(raw)) {
        return NULL;
    }
    memcpy(&typed, &raw, sizeof(typed));
    return typed;
}

static std::wstring lower_copy(const std::wstring &value) {
    std::wstring result = value;
    std::transform(result.begin(), result.end(), result.begin(),
            [](wchar_t c) { return (wchar_t)towlower(c); });
    return result;
}

static bool contains_ci(const std::wstring &lower_haystack,
        const wchar_t *lower_needle) {
    return lower_haystack.find(lower_needle) != std::wstring::npos;
}

static std::wstring win32_error_text(const wchar_t *operation, DWORD code) {
    wchar_t *message = NULL;
    std::wstring text(operation);
    text += L" failed (";
    text += std::to_wstring((unsigned long)code);
    text += L")";
    FormatMessageW(FORMAT_MESSAGE_ALLOCATE_BUFFER | FORMAT_MESSAGE_FROM_SYSTEM
                    | FORMAT_MESSAGE_IGNORE_INSERTS,
            NULL, code, 0, (wchar_t *)&message, 0, NULL);
    if (message != NULL) {
        text += L": ";
        text += message;
        LocalFree(message);
        while (!text.empty()
                && (text.back() == L'\r' || text.back() == L'\n'
                        || text.back() == L' ')) {
            text.pop_back();
        }
    }
    return text;
}

static std::wstring win32_error_text(const wchar_t *operation) {
    return win32_error_text(operation, GetLastError());
}

static std::wstring file_name_of(const std::wstring &path) {
    size_t slash = path.find_last_of(L"\\/");
    return slash == std::wstring::npos ? path : path.substr(slash + 1);
}

static std::wstring directory_of(const std::wstring &path) {
    size_t slash = path.find_last_of(L"\\/");
    return slash == std::wstring::npos ? std::wstring() : path.substr(0, slash);
}

static bool parse_process_id(const wchar_t *text, DWORD *out) {
    wchar_t *end = NULL;
    unsigned long value;
    if (text == NULL || *text == L'\0') {
        return false;
    }
    value = wcstoul(text, &end, 10);
    if (end == text || *end != L'\0' || value == 0
            || value > 0xFFFFFFFFul) {
        return false;
    }
    *out = (DWORD)value;
    return true;
}

static bool is_java_name(const std::wstring &name) {
    std::wstring lower = lower_copy(file_name_of(name));
    return lower == L"java.exe" || lower == L"javaw.exe";
}

static bool absolute_existing_file(const std::wstring &input,
        std::wstring *output, std::wstring *error) {
    wchar_t buffer[32768];
    DWORD length = GetFullPathNameW(input.c_str(),
            (DWORD)(sizeof(buffer) / sizeof(buffer[0])), buffer, NULL);
    DWORD attributes;
    if (length == 0 || length >= sizeof(buffer) / sizeof(buffer[0])) {
        *error = win32_error_text(L"GetFullPathNameW");
        return false;
    }
    attributes = GetFileAttributesW(buffer);
    if (attributes == INVALID_FILE_ATTRIBUTES) {
        *error = std::wstring(L"file not found: ") + buffer;
        return false;
    }
    if ((attributes & FILE_ATTRIBUTE_DIRECTORY) != 0) {
        *error = std::wstring(L"path is a directory: ") + buffer;
        return false;
    }
    output->assign(buffer, length);
    return true;
}

static bool default_dll_path(std::wstring *output) {
    wchar_t exe[32768];
    DWORD length = GetModuleFileNameW(NULL, exe,
            (DWORD)(sizeof(exe) / sizeof(exe[0])));
    std::wstring path;
    if (length == 0 || length >= sizeof(exe) / sizeof(exe[0])) {
        return false;
    }
    path.assign(exe, length);
    output->assign(directory_of(path));
    if (!output->empty()) {
        *output += L"\\";
    }
    *output += L"NyxwarePayload.dll";
    return true;
}

static bool read_pe_machine(const std::wstring &path, WORD *machine,
        std::wstring *error) {
    HANDLE file = CreateFileW(path.c_str(), GENERIC_READ,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL,
            OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    IMAGE_DOS_HEADER dos;
    IMAGE_NT_HEADERS32 nt;
    DWORD read = 0;

    if (file == INVALID_HANDLE_VALUE) {
        *error = win32_error_text(L"CreateFileW(dll)");
        return false;
    }
    if (!ReadFile(file, &dos, sizeof(dos), &read, NULL)
            || read != sizeof(dos) || dos.e_magic != IMAGE_DOS_SIGNATURE) {
        *error = L"DLL is not a PE file (missing MZ header)";
        CloseHandle(file);
        return false;
    }
    if (SetFilePointer(file, dos.e_lfanew, NULL, FILE_BEGIN)
            == INVALID_SET_FILE_POINTER) {
        *error = win32_error_text(L"SetFilePointer(dll)");
        CloseHandle(file);
        return false;
    }
    if (!ReadFile(file, &nt, sizeof(nt), &read, NULL)
            || read != sizeof(nt)
            || nt.Signature != IMAGE_NT_SIGNATURE) {
        *error = L"DLL is not a valid PE32/PE32+ image";
        CloseHandle(file);
        return false;
    }
    *machine = nt.FileHeader.Machine;
    CloseHandle(file);
    return true;
}

/* FNV-1a 64 over the on-disk image, so the console shows a real digest. */
static bool hash_file(const std::wstring &path, unsigned long long *hash,
        unsigned long long *size) {
    HANDLE file = CreateFileW(path.c_str(), GENERIC_READ,
            FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL,
            OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    unsigned char buffer[65536];
    DWORD read = 0;
    unsigned long long value = 1469598103934665603ull;
    unsigned long long total = 0;

    if (file == INVALID_HANDLE_VALUE) {
        return false;
    }
    while (ReadFile(file, buffer, sizeof(buffer), &read, NULL) && read > 0) {
        for (DWORD index = 0; index < read; index++) {
            value ^= buffer[index];
            value *= 1099511628211ull;
        }
        total += read;
    }
    CloseHandle(file);
    *hash = value;
    *size = total;
    return true;
}

static bool process_has_module(DWORD process_id, const std::wstring &module,
        bool *found, std::wstring *error) {
    HANDLE snapshot;
    MODULEENTRY32W entry;

    *found = false;
    snapshot = CreateToolhelp32Snapshot(
            TH32CS_SNAPMODULE | TH32CS_SNAPMODULE32, process_id);
    if (snapshot == INVALID_HANDLE_VALUE) {
        *error = win32_error_text(L"CreateToolhelp32Snapshot(modules)");
        return false;
    }
    memset(&entry, 0, sizeof(entry));
    entry.dwSize = sizeof(entry);
    if (Module32FirstW(snapshot, &entry)) {
        do {
            if (_wcsicmp(entry.szModule, module.c_str()) == 0) {
                *found = true;
                break;
            }
        } while (Module32NextW(snapshot, &entry));
    }
    CloseHandle(snapshot);
    return true;
}

static unsigned int process_thread_count(DWORD process_id) {
    HANDLE snapshot;
    THREADENTRY32 entry;
    unsigned int count = 0;

    snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPTHREAD, 0);
    if (snapshot == INVALID_HANDLE_VALUE) {
        return 0xFFFFFFFFu;
    }
    memset(&entry, 0, sizeof(entry));
    entry.dwSize = sizeof(entry);
    if (Thread32First(snapshot, &entry)) {
        do {
            if (entry.th32OwnerProcessID == process_id) {
                count++;
            }
        } while (Thread32Next(snapshot, &entry));
    }
    CloseHandle(snapshot);
    return count;
}

static bool process_module_base(DWORD process_id, const wchar_t *module,
        uintptr_t *base, std::wstring *error) {
    HANDLE snapshot;
    MODULEENTRY32W entry;

    *base = 0;
    snapshot = CreateToolhelp32Snapshot(
            TH32CS_SNAPMODULE | TH32CS_SNAPMODULE32, process_id);
    if (snapshot == INVALID_HANDLE_VALUE) {
        *error = win32_error_text(L"CreateToolhelp32Snapshot(module base)");
        return false;
    }
    memset(&entry, 0, sizeof(entry));
    entry.dwSize = sizeof(entry);
    if (Module32FirstW(snapshot, &entry)) {
        do {
            if (_wcsicmp(entry.szModule, module) == 0) {
                *base = (uintptr_t)entry.modBaseAddr;
                break;
            }
        } while (Module32NextW(snapshot, &entry));
    }
    CloseHandle(snapshot);
    return *base != 0;
}

/* PEB/RTL_USER_PROCESS_PARAMETERS offsets below are the stable x64 layout. */
static bool read_process_command_line(HANDLE process, std::wstring *output) {
    HMODULE ntdll;
    NtQueryInformationProcessFn query;
    LocalProcessBasicInformation basic;
    ULONG returned = 0;
    PVOID parameters = NULL;
    LocalUnicodeString command;
    std::wstring value;
    SIZE_T read = 0;

    ntdll = GetModuleHandleW(L"ntdll.dll");
    if (ntdll == NULL) {
        return false;
    }
    query = resolve_export<NtQueryInformationProcessFn>(ntdll,
            "NtQueryInformationProcess");
    if (query == NULL) {
        return false;
    }
    memset(&basic, 0, sizeof(basic));
    if (query(process, 0, &basic, sizeof(basic), &returned) < 0
            || basic.PebBaseAddress == NULL) {
        return false;
    }
    if (!ReadProcessMemory(process,
            (const BYTE *)basic.PebBaseAddress + 0x20, &parameters,
            sizeof(parameters), NULL) || parameters == NULL) {
        return false;
    }
    memset(&command, 0, sizeof(command));
    if (!ReadProcessMemory(process, (const BYTE *)parameters + 0x70,
            &command, sizeof(command), NULL)) {
        return false;
    }
    if (command.Length == 0 || command.MaximumLength == 0
            || command.Buffer == NULL
            || command.Length > 32766 * (int)sizeof(wchar_t)) {
        return false;
    }
    value.resize(command.Length / sizeof(wchar_t));
    if (!ReadProcessMemory(process, command.Buffer, &value[0],
            command.Length, &read) || read != command.Length) {
        return false;
    }
    *output = value;
    return true;
}

/* ------------------------------------------------------------------------- */
/* Process discovery                                                         */
/* ------------------------------------------------------------------------- */

struct Candidate {
    DWORD pid;
    std::wstring exe_name;
    std::wstring exe_path;
    std::wstring title;
    std::wstring command_line;
    bool jvm_loaded;
    bool jvm_known;
    unsigned int thread_count;
    int score;

    Candidate() : pid(0), jvm_loaded(false), jvm_known(false),
            thread_count(0), score(0) {
    }
};

struct TitleSearch {
    DWORD pid;
    std::wstring title;
};

static BOOL CALLBACK find_window_title(HWND window, LPARAM parameter) {
    TitleSearch *search = (TitleSearch *)parameter;
    DWORD pid = 0;
    int length;
    std::wstring title;

    if (!IsWindowVisible(window)) {
        return TRUE;
    }
    GetWindowThreadProcessId(window, &pid);
    if (pid != search->pid) {
        return TRUE;
    }
    length = GetWindowTextLengthW(window);
    if (length <= 0) {
        return TRUE;
    }
    title.resize((size_t)length + 1);
    length = GetWindowTextW(window, &title[0], length + 1);
    if (length <= 0) {
        return TRUE;
    }
    title.resize((size_t)length);
    if (search->title.empty()
            || contains_ci(lower_copy(title), L"minecraft")) {
        search->title = title;
        if (contains_ci(lower_copy(title), L"minecraft")) {
            return FALSE;
        }
    }
    return TRUE;
}

static int score_candidate(const Candidate &candidate) {
    std::wstring title = lower_copy(candidate.title);
    std::wstring command = lower_copy(candidate.command_line);
    std::wstring all = title + L" " + command;
    bool minecraft;
    bool version_189;
    int score = 0;

    minecraft = contains_ci(title, L"minecraft")
            || contains_ci(command, L"minecraft")
            || contains_ci(command, L"launchwrapper");
    version_189 = contains_ci(all, L"1.8.9");
    if (!minecraft || !version_189) {
        return 0;
    }
    score = 5;
    if (contains_ci(title, L"minecraft")) {
        score += 2;
    }
    if (contains_ci(title, L"1.8.9")) {
        score += 3;
    }
    if (contains_ci(command, L"launchwrapper")) {
        score += 3;
    }
    if (contains_ci(command, L"--version 1.8.9")) {
        score += 2;
    }
    if (lower_copy(candidate.exe_name) == L"javaw.exe") {
        score += 1;
    }
    if (candidate.jvm_known && candidate.jvm_loaded) {
        score += 2;
    }
    return score;
}

static std::vector<Candidate> enumerate_java_processes(void) {
    std::vector<Candidate> candidates;
    HANDLE snapshot;
    PROCESSENTRY32W entry;

    snapshot = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0);
    if (snapshot == INVALID_HANDLE_VALUE) {
        return candidates;
    }
    memset(&entry, 0, sizeof(entry));
    entry.dwSize = sizeof(entry);
    if (Process32FirstW(snapshot, &entry)) {
        do {
            Candidate candidate;
            HANDLE process;
            wchar_t path[32768];
            DWORD path_size;
            if (!is_java_name(entry.szExeFile)) {
                continue;
            }
            candidate.pid = entry.th32ProcessID;
            candidate.exe_name = entry.szExeFile;

            /* Zombie/stub process entries can linger in the process list with
             * the same command line as the real JVM (observed with redirected
             * launchers).  They have no threads and cannot be injected into,
             * so drop them before scoring. */
            candidate.thread_count = process_thread_count(candidate.pid);
            if (candidate.thread_count == 0) {
                continue;
            }

            process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION
                    | PROCESS_VM_READ, FALSE, candidate.pid);
            if (process != NULL) {
                DWORD exit_code = 0;
                if (GetExitCodeProcess(process, &exit_code)
                        && exit_code != STILL_ACTIVE) {
                    CloseHandle(process);
                    continue;
                }
                path_size = (DWORD)(sizeof(path) / sizeof(path[0]));
                if (QueryFullProcessImageNameW(process, 0, path, &path_size)) {
                    candidate.exe_path.assign(path, path_size);
                }
                read_process_command_line(process, &candidate.command_line);
                CloseHandle(process);
            } else {
                process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,
                        FALSE, candidate.pid);
                if (process != NULL) {
                    DWORD exit_code = 0;
                    if (GetExitCodeProcess(process, &exit_code)
                            && exit_code != STILL_ACTIVE) {
                        CloseHandle(process);
                        continue;
                    }
                    path_size = (DWORD)(sizeof(path) / sizeof(path[0]));
                    if (QueryFullProcessImageNameW(process, 0, path,
                            &path_size)) {
                        candidate.exe_path.assign(path, path_size);
                    }
                    CloseHandle(process);
                }
            }

            {
                bool found = false;
                std::wstring module_error;
                if (process_has_module(candidate.pid, L"jvm.dll", &found,
                        &module_error)) {
                    candidate.jvm_known = true;
                    candidate.jvm_loaded = found;
                }
            }

            TitleSearch search;
            search.pid = candidate.pid;
            EnumWindows(find_window_title, (LPARAM)&search);
            candidate.title = search.title;
            candidate.score = score_candidate(candidate);
            candidates.push_back(candidate);
        } while (Process32NextW(snapshot, &entry));
    }
    CloseHandle(snapshot);
    return candidates;
}

static std::wstring trim_for_display(const std::wstring &text,
        size_t limit) {
    if (text.size() <= limit) {
        return text;
    }
    return text.substr(0, limit) + L"...";
}

static void print_candidate(const Candidate &candidate, bool verbose) {
    const wchar_t *jvm = !candidate.jvm_known ? L"unknown"
            : (candidate.jvm_loaded ? L"yes" : L"no");
    wprintf(L"  [score %d] PID %lu  %ls  (jvm=%ls, threads=%lu)\n",
            candidate.score, (unsigned long)candidate.pid,
            candidate.exe_name.c_str(), jvm,
            candidate.thread_count == 0xFFFFFFFFu
                    ? 0ul : (unsigned long)candidate.thread_count);
    if (!candidate.title.empty()) {
        wprintf(L"      title: %ls\n",
                trim_for_display(candidate.title, 140).c_str());
    }
    if (verbose && !candidate.command_line.empty()) {
        wprintf(L"      cmd:   %ls\n",
                trim_for_display(candidate.command_line, 200).c_str());
    }
}

/* ------------------------------------------------------------------------- */
/* Shared log (console + GUI drawer)                                         */
/* ------------------------------------------------------------------------- */

struct LogLine {
    std::wstring tag;
    std::wstring text;
};

static CRITICAL_SECTION g_log_lock;
static std::vector<LogLine> g_log_lines;
static bool g_console_visible = true;
static bool g_ansi = false;
static DWORD g_start_tick = 0;

static const char *ANSI_GREEN = "\x1b[38;5;47m";
static const char *ANSI_DIM = "\x1b[90m";
static const char *ANSI_RED = "\x1b[91m";
static const char *ANSI_AMBER = "\x1b[93m";
static const char *ANSI_CYAN = "\x1b[38;5;51m";
static const char *ANSI_CRIMSON = "\x1b[38;5;196m";
static const char *ANSI_WHITE = "\x1b[97m";
static const char *ANSI_RESET = "\x1b[0m";

static const char *tag_color(const std::wstring &tag) {
    if (tag == L"ok") {
        return ANSI_GREEN;
    }
    if (tag == L"err") {
        return ANSI_RED;
    }
    if (tag == L"wait" || tag == L"warn") {
        return ANSI_AMBER;
    }
    if (tag == L"dll") {
        return ANSI_CYAN;
    }
    if (tag == L"sys" || tag == L"img") {
        return ANSI_DIM;
    }
    return ANSI_WHITE;
}

static void ui_init(void) {
    HANDLE out = GetStdHandle(STD_OUTPUT_HANDLE);
    DWORD mode = 0;

    g_start_tick = GetTickCount();
    SetConsoleTitleW(L"NYXWARE // hostile payload deployment");
    if (out == INVALID_HANDLE_VALUE || out == NULL) {
        return;
    }
    if (GetConsoleMode(out, &mode)
            && SetConsoleMode(out, mode | ENABLE_VIRTUAL_TERMINAL_PROCESSING)) {
        g_ansi = true;
    }
    SetConsoleTextAttribute(out, (WORD)(FOREGROUND_RED | FOREGROUND_INTENSITY));
}

/* One systemd-style console line. Plain ASCII, no ANSI required. */
static void console_emit(const wchar_t *tag, const std::wstring &text) {
    const wchar_t *label = L" INFO ";
    unsigned long elapsed = (unsigned long)(GetTickCount() - g_start_tick);

    if (tag != NULL) {
        if (wcscmp(tag, L"ok") == 0) {
            label = L"  OK  ";
        } else if (wcscmp(tag, L"err") == 0) {
            label = L" FAIL ";
        }
    }
    if (g_ansi) {
        fputs(ANSI_DIM, stdout);
    }
    wprintf(L"[ %6lu ms ] ", elapsed);
    if (g_ansi) {
        fputs(ANSI_RESET, stdout);
        fputs(tag_color(tag == NULL ? L"" : tag), stdout);
    }
    wprintf(L"[%ls]", label);
    if (g_ansi) {
        fputs(ANSI_RESET, stdout);
    }
    wprintf(L" %ls\n", text.c_str());
    fflush(stdout);
}

static void log_line(const wchar_t *tag, const std::wstring &text) {
    {
        EnterCriticalSection(&g_log_lock);
        LogLine line;
        line.tag = tag;
        line.text = text;
        g_log_lines.push_back(line);
        if (g_log_lines.size() > 4000) {
            g_log_lines.erase(g_log_lines.begin(),
                    g_log_lines.begin() + 1000);
        }
        LeaveCriticalSection(&g_log_lock);
    }
    if (g_console_visible) {
        console_emit(tag, text);
    }
}

/* Write the buffered log to the console again after it is re-opened. */
static void console_replay(void) {
    std::vector<LogLine> copy;
    EnterCriticalSection(&g_log_lock);
    copy = g_log_lines;
    LeaveCriticalSection(&g_log_lock);
    for (size_t index = 0; index < copy.size(); index++) {
        console_emit(copy[index].tag.c_str(), copy[index].text);
    }
}

static void show_console_window(void) {
    HWND console = GetConsoleWindow();
    if (console == NULL) {
        return;
    }
    if (!g_console_visible) {
        g_console_visible = true;
        ShowWindow(console, SW_SHOW);
        console_replay();
    }
    SetForegroundWindow(console);
}

static void logf(const wchar_t *tag, const wchar_t *format, ...) {
    wchar_t buffer[2048];
    va_list args;

    va_start(args, format);
    vswprintf(buffer, sizeof(buffer) / sizeof(buffer[0]), format, args);
    va_end(args);
    buffer[(sizeof(buffer) / sizeof(buffer[0])) - 1] = L'\0';
    log_line(tag, buffer);
}

static void console_bar(int percent, const std::wstring &label) {
    wchar_t bar[41];
    int filled;
    int index;

    if (!g_console_visible) {
        return;
    }
    if (percent < 0) {
        percent = 0;
    }
    if (percent > 100) {
        percent = 100;
    }
    filled = percent * 40 / 100;
    for (index = 0; index < 40; index++) {
        bar[index] = index < filled ? L'#' : L'-';
    }
    bar[40] = L'\0';

    if (g_ansi) {
        fputs(ANSI_GREEN, stdout);
    }
    wprintf(L"  [%ls]", bar);
    if (g_ansi) {
        fputs(ANSI_RESET, stdout);
    }
    wprintf(L" %3d%%  %ls\n", percent, label.c_str());
    fflush(stdout);
}

/* Spinner line for real waits (in-place, cleared before the next line). */
static void spin_frame(const wchar_t *label, int frame) {
    static const wchar_t *frames[] = { L"|", L"/", L"-", L"\\" };
    if (!g_console_visible) {
        return;
    }
    if (g_ansi) {
        fputs(ANSI_AMBER, stdout);
    }
    wprintf(L"\r  %ls  %ls  ", frames[frame % 4], label);
    if (g_ansi) {
        fputs(ANSI_RESET, stdout);
    }
    fflush(stdout);
}

static void spin_clear(void) {
    if (!g_console_visible) {
        return;
    }
    wprintf(L"\r%60ls\r", L"");
    fflush(stdout);
}

static void console_banner(void) {
    if (g_ansi) {
        fputs(ANSI_CRIMSON, stdout);
    }
    wprintf(L"\n");
    wprintf(L"   +--------------------------------------------------------------+\n");
    wprintf(L"   |  N Y X W A R E   //   P A Y L O A D   D E L I V E R Y        |\n");
    wprintf(L"   |  hostile class definition  ::  minecraft 1.8.9  ::  x64      |\n");
    wprintf(L"   +--------------------------------------------------------------+\n");
    wprintf(L"\n");
    wprintf(L"   root@localhost# ./injector --target auto --mode ghost\n");
    if (g_ansi) {
        fputs(ANSI_DIM, stdout);
    }
    wprintf(L"   nothing touches the disk  |  no service  |  no restart  |  no trace\n");
    wprintf(L"   classes are sealed, mapped and defined inside the game process\n");
    if (g_ansi) {
        fputs(ANSI_CRIMSON, stdout);
    }
    wprintf(L"\n   >> memory is hostile from here. detonation key: RSHIFT + END\n\n");
    if (g_ansi) {
        fputs(ANSI_RESET, stdout);
    }
    fflush(stdout);
}

static bool console_is_owned(void) {
    DWORD list[4];
    DWORD count = GetConsoleProcessList(list, 4);
    return count == 1;
}

static void console_hold(void) {
    if (!g_console_visible) {
        return;
    }
    wprintf(L"\n");
    if (g_ansi) {
        fputs(ANSI_DIM, stdout);
    }
    wprintf(L"  press any key to close this console");
    if (g_ansi) {
        fputs(ANSI_RESET, stdout);
    }
    fflush(stdout);
    (void)_getwch();
    wprintf(L"\n");
}

/* ------------------------------------------------------------------------- */
/* Injection                                                                 */
/* ------------------------------------------------------------------------- */

static bool g_target_is_x64 = false;

static bool target_is_x64(HANDLE process, std::wstring *reason) {
    typedef BOOL (WINAPI *IsWow64Process2Fn)(HANDLE, USHORT *, USHORT *);
    HMODULE kernel;
    IsWow64Process2Fn is_wow64_process2;

    kernel = GetModuleHandleW(L"kernel32.dll");
    is_wow64_process2 = resolve_export<IsWow64Process2Fn>(kernel,
            "IsWow64Process2");
    if (is_wow64_process2 != NULL) {
        USHORT process_machine = IMAGE_FILE_MACHINE_UNKNOWN;
        USHORT native_machine = IMAGE_FILE_MACHINE_UNKNOWN;
        if (!is_wow64_process2(process, &process_machine, &native_machine)) {
            *reason = win32_error_text(L"IsWow64Process2");
            return false;
        }
        if (process_machine == IMAGE_FILE_MACHINE_UNKNOWN
                && native_machine == IMAGE_FILE_MACHINE_AMD64) {
            return true;
        }
        if (process_machine == IMAGE_FILE_MACHINE_I386
                || native_machine == IMAGE_FILE_MACHINE_I386) {
            *reason = L"target is a 32-bit process (x86 JVM)";
        } else if (native_machine == IMAGE_FILE_MACHINE_ARM64) {
            *reason = L"target is an ARM64 process";
        } else {
            *reason = L"target is not an x64 process";
        }
        return false;
    }

    {
        BOOL wow64 = FALSE;
        if (!IsWow64Process(process, &wow64)) {
            *reason = win32_error_text(L"IsWow64Process");
            return false;
        }
        if (wow64) {
            *reason = L"target is a 32-bit (WOW64) process";
            return false;
        }
    }
    if (sizeof(void *) != 8) {
        *reason = L"this injector was built as 32-bit; rebuild it with -m64";
        return false;
    }
    return true;
}

/* Returns 0 = failure, 1 = injected, 2 = already loaded. */
static int deploy_payload(DWORD process_id, const std::wstring &dll_path,
        std::wstring *error) {
    std::wstring module_name = file_name_of(dll_path);
    HANDLE process = NULL;
    HANDLE thread = NULL;
    void *remote_path = NULL;
    HMODULE local_kernel = NULL;
    FARPROC local_load_library = NULL;
    uintptr_t remote_kernel = 0;
    LPTHREAD_START_ROUTINE remote_load_library = NULL;
    SIZE_T path_bytes = (dll_path.size() + 1) * sizeof(wchar_t);
    SIZE_T written = 0;
    DWORD exit_code = 0;
    DWORD started;
    int result = 0;
    int attempt;
    int frame = 0;
    bool found = false;

    if (!process_has_module(process_id, module_name, &found, error)) {
        return 0;
    }
    if (found) {
        return 2;
    }

    started = GetTickCount();
    process = OpenProcess(PROCESS_CREATE_THREAD | PROCESS_QUERY_INFORMATION
                    | PROCESS_VM_OPERATION | PROCESS_VM_WRITE
                    | PROCESS_VM_READ, FALSE, process_id);
    if (process == NULL) {
        *error = win32_error_text(L"OpenProcess");
        return 0;
    }
    logf(L"ok", L"OpenProcess(PID %lu) -> handle 0x%p  (%lu ms)",
            (unsigned long)process_id, (void *)process,
            (unsigned long)(GetTickCount() - started));

    if (!target_is_x64(process, error)) {
        goto cleanup;
    }
    g_target_is_x64 = true;
    logf(L"ok", L"architecture gate cleared (x64 JVM -> x64 loader)");

    started = GetTickCount();
    remote_path = VirtualAllocEx(process, NULL, path_bytes,
            MEM_COMMIT | MEM_RESERVE, PAGE_READWRITE);
    if (remote_path == NULL) {
        *error = win32_error_text(L"VirtualAllocEx");
        goto cleanup;
    }
    logf(L"ok", L"VirtualAllocEx(%lu bytes) at 0x%p  (%lu ms)",
            (unsigned long)path_bytes, remote_path,
            (unsigned long)(GetTickCount() - started));

    started = GetTickCount();
    if (!WriteProcessMemory(process, remote_path, dll_path.c_str(), path_bytes,
            &written) || written != path_bytes) {
        *error = win32_error_text(L"WriteProcessMemory");
        goto cleanup;
    }
    logf(L"ok", L"WriteProcessMemory: %lu bytes staged in the target  (%lu ms)",
            (unsigned long)written, (unsigned long)(GetTickCount() - started));

    local_kernel = GetModuleHandleW(L"kernel32.dll");
    if (local_kernel == NULL) {
        *error = win32_error_text(L"GetModuleHandleW(kernel32)");
        goto cleanup;
    }
    local_load_library = GetProcAddress(local_kernel, "LoadLibraryW");
    if (local_load_library == NULL) {
        *error = win32_error_text(L"GetProcAddress(LoadLibraryW)");
        goto cleanup;
    }
    if (!process_module_base(process_id, L"kernel32.dll", &remote_kernel,
            error)) {
        goto cleanup;
    }
    remote_load_library = (LPTHREAD_START_ROUTINE)(remote_kernel
            + ((uintptr_t)local_load_library - (uintptr_t)local_kernel));
    logf(L"ok", L"LoadLibraryW resolved in target at 0x%p",
            (void *)remote_load_library);

    started = GetTickCount();
    thread = CreateRemoteThread(process, NULL, 0, remote_load_library,
            remote_path, 0, NULL);
    if (thread == NULL) {
        *error = win32_error_text(L"CreateRemoteThread");
        goto cleanup;
    }
    logf(L"ok", L"CreateRemoteThread started (handle 0x%p)",
            (void *)thread);

    /* Real wait: animate while the remote thread runs, never fake a delay. */
    for (;;) {
        DWORD slice = WaitForSingleObject(thread, 60);
        if (slice == WAIT_OBJECT_0) {
            break;
        }
        if (slice != WAIT_TIMEOUT) {
            *error = win32_error_text(L"WaitForSingleObject(remote thread)");
            spin_clear();
            goto cleanup;
        }
        spin_frame(L"waiting for remote LoadLibraryW thread", frame++);
        if (GetTickCount() - started > 30000) {
            spin_clear();
            *error = L"remote LoadLibraryW did not finish within 30 seconds";
            goto cleanup;
        }
    }
    spin_clear();
    logf(L"ok", L"remote thread returned  (%lu ms)",
            (unsigned long)(GetTickCount() - started));

    if (!GetExitCodeThread(thread, &exit_code)) {
        *error = win32_error_text(L"GetExitCodeThread");
        goto cleanup;
    }
    if (exit_code == 0) {
        *error = L"LoadLibraryW failed in the target (exit code 0)";
        goto cleanup;
    }
    logf(L"ok", L"LoadLibraryW -> module base 0x%lx",
            (unsigned long)exit_code);

    started = GetTickCount();
    for (attempt = 0; attempt < 60; attempt++) {
        if (!process_has_module(process_id, module_name, &found, error)) {
            goto cleanup;
        }
        if (found) {
            break;
        }
        Sleep(50);
    }
    if (!found) {
        *error = L"LoadLibraryW returned, but the DLL is no longer mapped. "
                L"The bootstrap probably failed; check NyxwarePayload.log.";
        goto cleanup;
    }
    logf(L"ok", L"module mapped inside target, entry verified  (%lu ms)",
            (unsigned long)(GetTickCount() - started));
    result = 1;

cleanup:
    if (thread != NULL) {
        CloseHandle(thread);
    }
    if (remote_path != NULL && process != NULL) {
        VirtualFreeEx(process, remote_path, 0, MEM_RELEASE);
    }
    if (process != NULL) {
        CloseHandle(process);
    }
    return result;
}

/* Streams the DLL log file, line by line, until the payload is active. */
static bool stream_payload_log(const std::wstring &dll_path, int timeout_ms) {
    std::wstring log_path = directory_of(dll_path);
    if (!log_path.empty()) {
        log_path += L"\\";
    }
    log_path += L"NyxwarePayload.log";

    unsigned long long offset = 0;
    bool active = false;
    bool failed = false;
    DWORD start = GetTickCount();
    int frame = 0;
    unsigned char chunk[8192];

    {
        HANDLE probe = CreateFileW(log_path.c_str(), GENERIC_READ,
                FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL,
                OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
        if (probe != INVALID_HANDLE_VALUE) {
            LARGE_INTEGER size;
            if (GetFileSizeEx(probe, &size)) {
                offset = (unsigned long long)size.QuadPart;
            }
            CloseHandle(probe);
        }
    }

    while (!active && !failed
            && (int)(GetTickCount() - start) < timeout_ms) {
        HANDLE file = CreateFileW(log_path.c_str(), GENERIC_READ,
                FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, NULL,
                OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
        if (file != INVALID_HANDLE_VALUE) {
            LARGE_INTEGER size;
            if (GetFileSizeEx(file, &size)
                    && (unsigned long long)size.QuadPart > offset) {
                LARGE_INTEGER position;
                std::string pending;
                DWORD read = 0;
                position.QuadPart = (LONGLONG)offset;
                if (SetFilePointerEx(file, position, NULL, FILE_BEGIN)) {
                    while (ReadFile(file, chunk, sizeof(chunk), &read, NULL)
                            && read > 0) {
                        pending.append((const char *)chunk, read);
                        offset += read;
                    }
                }
                CloseHandle(file);
                file = INVALID_HANDLE_VALUE;
                if (!pending.empty()) {
                    size_t start_index = 0;
                    spin_clear();
                    for (;;) {
                        size_t end = pending.find('\n', start_index);
                        if (end == std::string::npos) {
                            break;
                        }
                        std::string line = pending.substr(start_index,
                                end - start_index);
                        start_index = end + 1;
                        while (!line.empty()
                                && (line.back() == '\r' || line.back() == '\n')) {
                            line.pop_back();
                        }
                        if (line.empty()) {
                            continue;
                        }
                        /* "[date time][LEVEL] message" -> message */
                        size_t cut = line.find("] ");
                        if (line.size() > 2 && line[0] == '['
                                && cut != std::string::npos) {
                            line = line.substr(cut + 2);
                        }
                        std::wstring wide(line.begin(), line.end());
                        {
                            const wchar_t *tag = L"dll";
                            if (wide.find(L"payload is active") != std::wstring::npos
                                    || wide.find(L"Launch.classLoader resolved") != std::wstring::npos
                                    || wide.find(L"NativeBridge.signalUnload/isLoaded registered") != std::wstring::npos) {
                                tag = L"ok";
                            } else if (wide.find(L"bootstrap failed") != std::wstring::npos
                                    || wide.find(L"worker exiting (1)") != std::wstring::npos
                                    || wide.find(L"failed") != std::wstring::npos) {
                                tag = L"err";
                            }
                            log_line(tag, wide);
                        }
                        if (wide.find(L"payload is active") != std::wstring::npos) {
                            active = true;
                        }
                        if (wide.find(L"bootstrap failed") != std::wstring::npos
                                || wide.find(L"worker exiting (1)") != std::wstring::npos) {
                            failed = true;
                        }
                    }
                }
            }
            if (file != INVALID_HANDLE_VALUE) {
                CloseHandle(file);
            }
        }
        if (active || failed) {
            break;
        }
        spin_frame(L"waiting for the java-side bootstrap", frame++);
        Sleep(50);
    }
    spin_clear();
    return active;
}

/* ------------------------------------------------------------------------- */
/* Boot sequence                                                             */
/* ------------------------------------------------------------------------- */

static std::wstring g_dll_path;
static std::wstring g_dll_name;
static unsigned long long g_dll_size = 0;
static bool g_boot_succeeded = false;

static bool verify_payload_image(const std::wstring &path,
        std::wstring *error) {
    DWORD started = GetTickCount();
    WORD machine = 0;
    unsigned long long hash = 0;
    unsigned long long size = 0;

    if (!read_pe_machine(path, &machine, error)) {
        return false;
    }
    if (machine != IMAGE_FILE_MACHINE_AMD64) {
        wchar_t text[256];
        swprintf(text, 256, L"%ls is not a 64-bit DLL (PE machine 0x%04x)",
                file_name_of(path).c_str(), (unsigned)machine);
        *error = text;
        return false;
    }
    if (!hash_file(path, &hash, &size)) {
        *error = L"could not read the payload image";
        return false;
    }
    g_dll_size = size;
    logf(L"sys", L"%ls  %llu bytes  PE32+ x86-64",
            file_name_of(path).c_str(), size);
    logf(L"sys", L"fnv1a64 0x%016llx  XOR base 0x%02X",
            hash, (unsigned)NYXWARE_PAYLOAD_XOR_BASE);
    logf(L"ok", L"validated %u-class payload buffer (%u bytecode bytes) in %lu ms",
            (unsigned)NYXWARE_PAYLOAD_CLASS_COUNT,
            (unsigned)NYXWARE_PAYLOAD_BYTE_COUNT,
            (unsigned long)(GetTickCount() - started));
    console_bar(12, L"payload image");
    return true;
}

static int boot(int argc, wchar_t **argv, int *out_pid, bool *have_pid_out) {
    std::wstring error;
    bool have_dll = false;
    bool list_only = false;
    bool have_pid = false;
    DWORD explicit_pid = 0;
    DWORD started;
    std::vector<Candidate> candidates;
    Candidate *target = NULL;
    std::vector<Candidate> matches;
    int result;

    for (int index = 1; index < argc; index++) {
        std::wstring argument = argv[index];
        if (argument == L"--help" || argument == L"-h"
                || argument == L"/?") {
            return 100;
        } else if (argument == L"--list" || argument == L"-l") {
            list_only = true;
        } else if (argument == L"--no-gui") {
            /* Accepted for scripts; also parsed in wmain(). */
        } else if (argument == L"--pid" || argument == L"-p") {
            if (++index >= argc || !parse_process_id(argv[index],
                    &explicit_pid)) {
                logf(L"err", L"invalid or missing --pid value");
                return 2;
            }
            have_pid = true;
        } else if (argument == L"--dll" || argument == L"-d") {
            if (++index >= argc) {
                logf(L"err", L"missing --dll value");
                return 2;
            }
            g_dll_path = argv[index];
            have_dll = true;
        } else if (!argument.empty() && argument[0] == L'-') {
            logf(L"err", L"unknown option: %ls", argument.c_str());
            return 100;
        } else if (!have_pid && !have_dll
                && parse_process_id(argument.c_str(), &explicit_pid)) {
            have_pid = true;
        } else if (!have_dll) {
            g_dll_path = argument;
            have_dll = true;
        } else {
            logf(L"err", L"unexpected argument: %ls", argument.c_str());
            return 100;
        }
    }

    if (sizeof(void *) != 8) {
        logf(L"err", L"injector is 32-bit; rebuild it with 64-bit g++ (-m64)");
        return 2;
    }

    console_banner();
    logf(L"sys", L"injector x64 // console vtp=%ls // pid %lu",
            g_ansi ? L"on" : L"off", (unsigned long)GetCurrentProcessId());

    if (!have_dll && !default_dll_path(&g_dll_path)) {
        logf(L"err", L"could not resolve the injector directory");
        return 2;
    }
    {
        std::wstring absolute;
        if (!absolute_existing_file(g_dll_path, &absolute, &error)) {
            logf(L"err", L"payload image: %ls", error.c_str());
            return 2;
        }
        g_dll_path = absolute;
        g_dll_name = file_name_of(g_dll_path);
    }
    if (!verify_payload_image(g_dll_path, &error)) {
        logf(L"err", L"%ls", error.c_str());
        return 2;
    }

    started = GetTickCount();
    candidates = enumerate_java_processes();
    logf(L"scan", L"process table scanned: %lu java process(es)  (%lu ms)",
            (unsigned long)candidates.size(),
            (unsigned long)(GetTickCount() - started));
    for (size_t index = 0; index < candidates.size(); index++) {
        logf(L"scan", L"score %d  PID %lu  %ls  jvm=%ls  threads=%lu",
                candidates[index].score,
                (unsigned long)candidates[index].pid,
                candidates[index].exe_name.c_str(),
                !candidates[index].jvm_known ? L"?" :
                        (candidates[index].jvm_loaded ? L"yes" : L"no"),
                candidates[index].thread_count == 0xFFFFFFFFu ? 0ul
                        : (unsigned long)candidates[index].thread_count);
    }
    console_bar(30, L"process scan");

    if (list_only) {
        if (candidates.empty()) {
            logf(L"warn", L"no java.exe/javaw.exe processes on the process table");
            return 0;
        }
        logf(L"ok", L"%lu java process(es) found",
                (unsigned long)candidates.size());
        wprintf(L"  ------------------------------------------------------------\n");
        for (size_t index = 0; index < candidates.size(); index++) {
            print_candidate(candidates[index], true);
        }
        wprintf(L"  ------------------------------------------------------------\n");
        logf(L"sys", L"a score >= 5 marks a detected Minecraft 1.8.9 process");
        return 0;
    }

    if (have_pid) {
        if (explicit_pid == GetCurrentProcessId()) {
            logf(L"err", L"refusing to inject into the injector itself");
            return 2;
        }
        for (size_t index = 0; index < candidates.size(); index++) {
            if (candidates[index].pid == explicit_pid) {
                target = &candidates[index];
                break;
            }
        }
        if (target == NULL) {
            HANDLE process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,
                    FALSE, explicit_pid);
            bool has_jvm = false;
            if (process == NULL) {
                logf(L"err", L"cannot open PID %lu: %ls",
                        (unsigned long)explicit_pid,
                        win32_error_text(L"OpenProcess").c_str());
                return 2;
            }
            if (!process_has_module(explicit_pid, L"jvm.dll", &has_jvm,
                    &error)) {
                CloseHandle(process);
                logf(L"err", L"%ls", error.c_str());
                return 2;
            }
            CloseHandle(process);
            if (!has_jvm) {
                logf(L"err", L"PID %lu is not a Java process (jvm.dll is not loaded)",
                        (unsigned long)explicit_pid);
                return 2;
            }
            logf(L"err", L"PID %lu is Java but was not identified as Minecraft 1.8.9",
                    (unsigned long)explicit_pid);
            logf(L"sys", L"run NyxwareInjector.exe --list to inspect it first");
            return 2;
        }
        logf(L"lock", L"target locked by explicit PID: %lu",
                (unsigned long)target->pid);
    } else {
        for (size_t index = 0; index < candidates.size(); index++) {
            if (candidates[index].score > 0
                    && !(candidates[index].jvm_known
                            && !candidates[index].jvm_loaded)) {
                matches.push_back(candidates[index]);
            }
        }
        if (matches.empty()) {
            logf(L"err", L"no running Minecraft 1.8.9 process was found");
            logf(L"sys", L"start the game first, then run NyxwareInjector.exe");
            return 1;
        }
        std::sort(matches.begin(), matches.end(),
                [](const Candidate &a, const Candidate &b) {
                    return a.score > b.score;
                });
        if (matches.size() > 1 && matches[0].score == matches[1].score) {
            logf(L"err", L"multiple equally likely Minecraft 1.8.9 processes");
            logf(L"sys", L"choose one with --pid");
            for (size_t index = 0; index < matches.size(); index++) {
                print_candidate(matches[index], true);
            }
            return 2;
        }
        target = &matches[0];
        logf(L"lock", L"target acquired by signature scan");
    }
    console_bar(40, L"target locked");

    logf(L"ok", L"located %ls, read PID %lu from the process table",
            target->exe_name.c_str(), (unsigned long)target->pid);
    logf(L"sys", L"target %ls  PID %lu  score %d",
            target->exe_name.c_str(), (unsigned long)target->pid,
            target->score);
    if (!target->title.empty()) {
        logf(L"sys", L"window \"%ls\"",
                trim_for_display(target->title, 80).c_str());
    }

    result = deploy_payload(target->pid, g_dll_path, &error);
    if (result == 0) {
        logf(L"err", L"injection aborted: %ls", error.c_str());
        return 3;
    }
    if (result == 2) {
        logf(L"warn", L"%ls is already loaded inside PID %lu",
                g_dll_name.c_str(), (unsigned long)target->pid);
        logf(L"sys", L"no second bootstrap was started");
        g_boot_succeeded = true;
        *out_pid = (int)target->pid;
        *have_pid_out = true;
        console_bar(100, L"already resident");
        return 0;
    }

    console_bar(80, L"module mapped");

    logf(L"wait", L"streaming the payload worker log for hook completion");
    if (stream_payload_log(g_dll_path, 20000)) {
        logf(L"ok", L"java-side bootstrap reported active");
    } else {
        logf(L"warn", L"bootstrap log did not confirm 'payload is active' yet");
        logf(L"sys", L"check %ls\\NyxwarePayload.log",
                directory_of(g_dll_path).c_str());
    }
    console_bar(100, L"payload resident");

    *out_pid = (int)target->pid;
    *have_pid_out = true;
    g_boot_succeeded = true;
    return 0;
}

static void print_usage(void) {
    wprintf(L"Nyxware Injector (x64)\n\n");
    wprintf(L"Usage: NyxwareInjector.exe [options] [pid] [dll]\n\n");
    wprintf(L"Options:\n");
    wprintf(L"  --pid <pid>   target a specific java.exe/javaw.exe process\n");
    wprintf(L"  --dll <path>  DLL to inject (default: NyxwarePayload.dll beside this EXE)\n");
    wprintf(L"  --list        list running Java processes and Minecraft 1.8.9 scores\n");
    wprintf(L"  --no-gui      keep the console and do not open the injector window\n");
    wprintf(L"  --help        show this help\n\n");
    wprintf(L"Without --pid the injector selects the single best Minecraft 1.8.9\n");
    wprintf(L"process found by window title or command line.\n");
    wprintf(L"\nOn success the console is hidden and the injector window opens.\n");
    wprintf(L"On failure the console stays open so the error is readable.\n");
}

/* ------------------------------------------------------------------------- */
/* GUI                                                                        */
/* ------------------------------------------------------------------------- */

#define UI_WM_INJECT_DONE (WM_APP + 1)

/* Colours are BGR (0x00BBGGRR), the order rgb() reads them in. */
static const DWORD COL_BG = 0x0A0605;
static const DWORD COL_CARD = 0x140E0C;
static const DWORD COL_CARD_HOT = 0x241A17;
static const DWORD COL_BORDER = 0x2A1020;
static const DWORD COL_ACCENT = 0x552DFF;
static const DWORD COL_ACCENT_DARK = 0x060212;
static const DWORD COL_TEXT = 0xFAF4F2;
static const DWORD COL_MUTED = 0x96847E;
static const DWORD COL_RED = 0x3B3BFF;
static const DWORD COL_AMBER = 0x20B0FF;
static const DWORD COL_LOG_BG = 0x0C0807;
static const DWORD COL_SIGNAL = 0x7AE02F;

struct UiState {
    bool has_target;
    DWORD pid;
    std::wstring exe_name;
    std::wstring title;
    bool resident;
    bool busy;
    bool log_open;
    int hot; /* 0 none, 1 minimize, 2 close, 3 inject, 4 log, 5 console */
    std::wstring status;
    int status_kind; /* 0 dim, 1 ok, 2 error, 3 busy */
    float scale;
    RECT min_rect;
    RECT close_rect;
    RECT inject_rect;
    RECT log_rect;
    RECT console_rect;
};

static UiState g_ui;
static HWND g_hwnd = NULL;
static std::wstring g_job_error;

static int dp(int value) {
    return (int)lround((double)value * (double)g_ui.scale);
}

static Gdiplus::Color rgb(DWORD value, BYTE alpha = 255) {
    return Gdiplus::Color(alpha, (BYTE)(value & 0xFF),
            (BYTE)((value >> 8) & 0xFF), (BYTE)((value >> 16) & 0xFF));
}

typedef BOOL (WINAPI *SetDpiContextFn)(HANDLE);
typedef BOOL (WINAPI *SetDpiAwareFn)(void);

static void enable_dpi_awareness(void) {
    HMODULE user32 = GetModuleHandleW(L"user32.dll");
    SetDpiContextFn set_context;
    SetDpiAwareFn set_aware;

    if (user32 == NULL) {
        return;
    }
    set_context = resolve_export<SetDpiContextFn>(user32,
            "SetProcessDpiAwarenessContext");
    if (set_context != NULL && set_context((HANDLE)(INT_PTR)-4)) {
        return;
    }
    set_aware = resolve_export<SetDpiAwareFn>(user32, "SetProcessDPIAware");
    if (set_aware != NULL) {
        set_aware();
    }
}

static float dpi_scale(HWND hwnd) {
    typedef UINT (WINAPI *GetDpiFn)(HWND);
    static GetDpiFn get_dpi = NULL;
    static bool loaded = false;
    UINT dpi = 96;

    if (!loaded) {
        HMODULE user32 = GetModuleHandleW(L"user32.dll");
        get_dpi = resolve_export<GetDpiFn>(user32, "GetDpiForWindow");
        loaded = true;
    }
    if (get_dpi != NULL && hwnd != NULL) {
        dpi = get_dpi(hwnd);
    }
    if (dpi == 0) {
        dpi = 96;
    }
    return (float)dpi / 96.0f;
}

static void fill_round(Gdiplus::Graphics &g, const RECT &r, int radius,
        DWORD fill, DWORD border) {
    float x = (float)r.left;
    float y = (float)r.top;
    float w = (float)(r.right - r.left);
    float h = (float)(r.bottom - r.top);
    float d = (float)(radius * 2);

    if (w <= 0 || h <= 0) {
        return;
    }
    if (d > w) {
        d = w;
    }
    if (d > h) {
        d = h;
    }
    Gdiplus::GraphicsPath path;
    path.AddArc(x, y, d, d, 180.0f, 90.0f);
    path.AddArc(x + w - d, y, d, d, 270.0f, 90.0f);
    path.AddArc(x + w - d, y + h - d, d, d, 0.0f, 90.0f);
    path.AddArc(x, y + h - d, d, d, 90.0f, 90.0f);
    path.CloseFigure();

    Gdiplus::SolidBrush brush(rgb(fill));
    g.FillPath(&brush, &path);
    if (border != fill) {
        Gdiplus::Pen pen(rgb(border), 1.0f);
        g.DrawPath(&pen, &path);
    }
}

static void draw_text(Gdiplus::Graphics &g, const std::wstring &text,
        const RECT &r, float size, int bold, DWORD color, int align) {
    Gdiplus::FontFamily family(L"Segoe UI");
    Gdiplus::Font font(&family, size, bold ? Gdiplus::FontStyleBold
            : Gdiplus::FontStyleRegular, Gdiplus::UnitPixel);
    Gdiplus::SolidBrush brush(rgb(color));
    Gdiplus::StringFormat format;
    format.SetTrimming(Gdiplus::StringTrimmingEllipsisCharacter);
    format.SetFormatFlags(Gdiplus::StringFormatFlagsNoWrap);
    format.SetLineAlignment(Gdiplus::StringAlignmentCenter);
    format.SetAlignment(align == 0 ? Gdiplus::StringAlignmentNear
            : (align == 1 ? Gdiplus::StringAlignmentCenter
                    : Gdiplus::StringAlignmentFar));
    g.DrawString(text.c_str(), -1, &font,
            Gdiplus::RectF((float)r.left, (float)r.top,
                    (float)(r.right - r.left), (float)(r.bottom - r.top)),
            &format, &brush);
}

static void draw_mono(Gdiplus::Graphics &g, const std::wstring &text,
        const RECT &r, float size, DWORD color) {
    Gdiplus::FontFamily mono(L"Consolas");
    Gdiplus::FontFamily fallback(L"Courier New");
    Gdiplus::FontFamily *family = mono.GetLastStatus() == Gdiplus::Ok
            ? &mono : &fallback;
    Gdiplus::Font font(family, size, Gdiplus::FontStyleRegular,
            Gdiplus::UnitPixel);
    Gdiplus::SolidBrush brush(rgb(color));
    Gdiplus::StringFormat format;
    format.SetTrimming(Gdiplus::StringTrimmingEllipsisCharacter);
    format.SetFormatFlags(Gdiplus::StringFormatFlagsNoWrap);
    format.SetLineAlignment(Gdiplus::StringAlignmentCenter);
    format.SetAlignment(Gdiplus::StringAlignmentNear);
    g.DrawString(text.c_str(), -1, &font,
            Gdiplus::RectF((float)r.left, (float)r.top,
                    (float)(r.right - r.left), (float)(r.bottom - r.top)),
            &format, &brush);
}

static void draw_pill(Gdiplus::Graphics &g, int right, int center_y,
        const std::wstring &label, DWORD color, int width) {
    int h = dp(22);
    int w = dp(width);
    RECT pill;
    RECT text;
    pill.left = right - w;
    pill.top = center_y - h / 2;
    pill.right = right;
    pill.bottom = pill.top + h;
    fill_round(g, pill, dp(11), COL_BG, COL_BORDER);
    text = pill;
    text.left += dp(10);
    text.right -= dp(10);
    draw_text(g, label, text, (float)dp(10), 1, color, 1);
}

static DWORD blend(DWORD a, DWORD b, int amount) {
    int red;
    int green;
    int blue;

    if (amount < 0) {
        amount = 0;
    }
    if (amount > 100) {
        amount = 100;
    }
    red = (int)(a & 0xFF)
            + ((int)(b & 0xFF) - (int)(a & 0xFF)) * amount / 100;
    green = (int)((a >> 8) & 0xFF)
            + ((int)((b >> 8) & 0xFF) - (int)((a >> 8) & 0xFF)) * amount / 100;
    blue = (int)((a >> 16) & 0xFF)
            + ((int)((b >> 16) & 0xFF) - (int)((a >> 16) & 0xFF)) * amount / 100;
    return (DWORD)(red | (green << 8) | (blue << 16));
}

/* ------------------------------------------------------------------ */
/* Hostile background: code rain, scanlines and the skull mark         */
/* ------------------------------------------------------------------ */

#define RAIN_MAX_COLUMNS 200

struct RainColumn {
    float y;
    float speed;
    wchar_t glyph;
};

static RainColumn g_rain[RAIN_MAX_COLUMNS];
static int g_rain_count = 0;
static int g_rain_width = 0;
static int g_anim_tick = 0;
static unsigned int g_rng = 0x1F123BB5u;

static const wchar_t *RAIN_GLYPHS = L"0123456789ABCDEF#$%&@*+=<>/|:;!";

static unsigned int next_rand(void) {
    g_rng = g_rng * 1664525u + 1013904223u;
    return g_rng >> 8;
}

static int glyph_count(void) {
    return (int)wcslen(RAIN_GLYPHS);
}

static void rain_ensure(int width, int height) {
    int cell = dp(18);
    int count;

    if (cell < 8) {
        cell = 8;
    }
    count = width / cell;
    if (count > RAIN_MAX_COLUMNS) {
        count = RAIN_MAX_COLUMNS;
    }
    if (count < 1) {
        count = 1;
    }
    if (count == g_rain_count && width == g_rain_width) {
        return;
    }
    g_rain_count = count;
    g_rain_width = width;
    for (int index = 0; index < count; index++) {
        g_rain[index].y = -(float)(next_rand() % (unsigned)(height + 80));
        g_rain[index].speed = 0.7f + (float)(next_rand() % 100) / 55.0f;
        g_rain[index].glyph = RAIN_GLYPHS[next_rand() % (unsigned)glyph_count()];
    }
}

static void rain_step(int height) {
    for (int index = 0; index < g_rain_count; index++) {
        g_rain[index].y += g_rain[index].speed;
        if (g_rain[index].y > (float)height + 30.0f) {
            g_rain[index].y = -(float)(next_rand() % 240);
            g_rain[index].speed = 0.7f + (float)(next_rand() % 100) / 55.0f;
        }
        if ((next_rand() & 0x1F) == 0) {
            g_rain[index].glyph = RAIN_GLYPHS[next_rand() % (unsigned)glyph_count()];
        }
    }
    g_anim_tick++;
}

static void paint_rain(Gdiplus::Graphics &g, int width, int height) {
    float cell = (float)dp(16);
    float glyph_h = (float)dp(13);
    Gdiplus::FontFamily mono(L"Consolas");
    Gdiplus::Font font(&mono, (float)dp(12), Gdiplus::FontStyleRegular,
            Gdiplus::UnitPixel);
    Gdiplus::SolidBrush head(Gdiplus::Color(135, 0xB4, 0xFF, 0xD2));

    rain_ensure(width, height);
    for (int index = 0; index < g_rain_count; index++) {
        float x = (float)index * cell + (float)dp(7);
        float y = g_rain[index].y;

        if (y < -(float)dp(80) || y > (float)height + (float)dp(30)) {
            continue;
        }
        for (int tail = 0; tail < 5; tail++) {
            BYTE alpha = (BYTE)(86 - tail * 15);
            Gdiplus::Pen pen(Gdiplus::Color(alpha, 0x2F, 0xE0, 0x7A),
                    (float)dp(1));
            g.DrawLine(&pen, x, y - (float)tail * glyph_h, x,
                    y - (float)(tail + 1) * glyph_h);
        }
        if (mono.GetLastStatus() == Gdiplus::Ok) {
            wchar_t one[2];
            one[0] = g_rain[index].glyph;
            one[1] = L'\0';
            g.DrawString(one, 1, &font,
                    Gdiplus::PointF(x, y - glyph_h), &head);
        }
    }
}

static void paint_scanlines(Gdiplus::Graphics &g, int width, int height) {
    int step = dp(3);
    int sweep;
    Gdiplus::Pen line(Gdiplus::Color(46, 0, 0, 0), 1.0f);
    Gdiplus::Pen glow(Gdiplus::Color(24, 0xFF, 0x3B, 0x5C), (float)dp(2));

    if (step < 2) {
        step = 2;
    }
    for (int y = 0; y < height; y += step) {
        g.DrawLine(&line, 0.0f, (float)y, (float)width, (float)y);
    }
    sweep = (int)((unsigned)g_anim_tick * (unsigned)dp(7)
            % (unsigned)(height + 1));
    g.DrawLine(&glow, 0.0f, (float)sweep, (float)width, (float)sweep);
}

static void draw_skull(Gdiplus::Graphics &g, float x, float y, float s,
        DWORD color) {
    Gdiplus::SolidBrush ink(rgb(color));
    Gdiplus::SolidBrush hole(rgb(COL_BG));
    Gdiplus::Pen teeth(rgb(COL_BG), (float)dp(1));
    Gdiplus::PointF nose[3];

    g.FillEllipse(&ink, x, y, s, s * 0.92f);
    g.FillRectangle(&ink, x + s * 0.30f, y + s * 0.56f, s * 0.40f, s * 0.40f);
    g.FillEllipse(&hole, x + s * 0.19f, y + s * 0.29f, s * 0.24f, s * 0.26f);
    g.FillEllipse(&hole, x + s * 0.57f, y + s * 0.29f, s * 0.24f, s * 0.26f);
    nose[0] = Gdiplus::PointF(x + s * 0.50f, y + s * 0.46f);
    nose[1] = Gdiplus::PointF(x + s * 0.43f, y + s * 0.64f);
    nose[2] = Gdiplus::PointF(x + s * 0.57f, y + s * 0.64f);
    g.FillPolygon(&hole, nose, 3);
    for (int index = 0; index < 3; index++) {
        float tx = x + s * 0.37f + (float)index * s * 0.12f;
        g.DrawLine(&teeth, tx, y + s * 0.66f, tx, y + s * 0.94f);
    }
}

static void layout(HWND hwnd) {
    RECT client;
    int width;
    int bar;
    int button_w;
    int button_h;
    int top;

    GetClientRect(hwnd, &client);
    width = client.right - client.left;
    bar = dp(46);

    button_w = dp(30);
    button_h = dp(28);
    top = (bar - button_h) / 2;
    g_ui.close_rect.left = width - dp(12) - button_w;
    g_ui.close_rect.top = top;
    g_ui.close_rect.right = width - dp(12);
    g_ui.close_rect.bottom = top + button_h;
    g_ui.min_rect = g_ui.close_rect;
    g_ui.min_rect.right -= button_w + dp(4);
    g_ui.min_rect.left -= button_w + dp(4);

    g_ui.inject_rect.left = dp(22);
    g_ui.inject_rect.top = dp(194);
    g_ui.inject_rect.right = g_ui.inject_rect.left + dp(300);
    g_ui.inject_rect.bottom = g_ui.inject_rect.top + dp(54);

    g_ui.log_rect.left = dp(22);
    g_ui.log_rect.top = dp(264);
    g_ui.log_rect.right = g_ui.log_rect.left + dp(120);
    g_ui.log_rect.bottom = g_ui.log_rect.top + dp(32);

    g_ui.console_rect = g_ui.log_rect;
    g_ui.console_rect.left = g_ui.log_rect.right + dp(10);
    g_ui.console_rect.right = g_ui.console_rect.left + dp(110);
}

static int client_height(void) {
    return g_ui.log_open ? dp(470) : dp(320);
}

static int client_width(void) {
    return dp(760);
}

static void apply_size(void) {
    if (g_hwnd == NULL) {
        return;
    }
    SetWindowPos(g_hwnd, NULL, 0, 0, client_width(), client_height(),
            SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE);
    layout(g_hwnd);
    InvalidateRect(g_hwnd, NULL, FALSE);
}

static DWORD status_color(void) {
    switch (g_ui.status_kind) {
    case 1:
        return COL_ACCENT;
    case 2:
        return COL_RED;
    case 3:
        return COL_AMBER;
    default:
        return COL_MUTED;
    }
}

static void paint_cards(Gdiplus::Graphics &g, int width) {
    int card_y = dp(64);
    int card_h = dp(112);
    int gap = dp(14);
    int pad = dp(22);
    int card_w = (width - pad * 2 - gap) / 2;
    RECT left;
    RECT right;
    RECT text;

    left.left = pad;
    left.top = card_y;
    left.right = pad + card_w;
    left.bottom = card_y + card_h;
    right.left = left.right + gap;
    right.top = card_y;
    right.right = width - pad;
    right.bottom = card_y + card_h;

    /* Target card */
    fill_round(g, left, dp(10), COL_CARD, COL_BORDER);
    text = left;
    text.left += dp(16);
    text.top += dp(12);
    text.right -= dp(16);
    text.bottom = text.top + dp(16);
    draw_text(g, L"TARGET // LOCKED", text, (float)dp(10), 1, COL_MUTED, 0);

    text.top = left.top + dp(32);
    text.bottom = text.top + dp(26);
    draw_text(g, g_ui.has_target ? g_ui.exe_name : L"NO SIGNAL",
            text, (float)dp(19), 1, COL_TEXT, 0);

    text.top = left.top + dp(62);
    text.bottom = text.top + dp(16);
    if (g_ui.has_target) {
        draw_text(g, L"PID " + std::to_wstring((unsigned long)g_ui.pid)
                        + L"   |   x64 JVM   |   jvm.dll pinned",
                text, (float)dp(11), 0, COL_MUTED, 0);
    } else {
        draw_text(g, L"sweeping for javaw.exe / java.exe", text,
                (float)dp(11), 0, COL_MUTED, 0);
    }

    text.top = left.top + dp(82);
    text.bottom = text.top + dp(16);
    draw_text(g, g_ui.title.empty() ? L"no game window on the wire"
                    : g_ui.title,
            text, (float)dp(11), 0, COL_MUTED, 0);

    draw_pill(g, left.right - dp(14), left.top + dp(20),
            g_ui.has_target ? L"LOCKED" : L"HUNTING",
            g_ui.has_target ? COL_ACCENT : COL_AMBER, 84);

    /* Payload card */
    fill_round(g, right, dp(10), COL_CARD, COL_BORDER);
    text = right;
    text.left += dp(16);
    text.top += dp(12);
    text.right -= dp(16);
    text.bottom = text.top + dp(16);
    draw_text(g, L"PAYLOAD // XOR-SEALED", text, (float)dp(10), 1, COL_MUTED, 0);

    text.top = right.top + dp(32);
    text.bottom = text.top + dp(26);
    draw_text(g, std::to_wstring((unsigned)NYXWARE_PAYLOAD_CLASS_COUNT)
                    + L" classes",
            text, (float)dp(19), 1, COL_TEXT, 0);

    {
        wchar_t buffer[160];
        double megabytes = (double)NYXWARE_PAYLOAD_BYTE_COUNT
                / (1024.0 * 1024.0);
        swprintf(buffer, 160,
                L"%.1f MB bytecode  |  key 0x%02X  |  0 files on disk",
                megabytes, (unsigned)NYXWARE_PAYLOAD_XOR_BASE);
        text.top = right.top + dp(62);
        text.bottom = text.top + dp(16);
        draw_text(g, buffer, text, (float)dp(11), 0, COL_MUTED, 0);
    }

    {
        wchar_t buffer[160];
        swprintf(buffer, 160, L"%llu byte image  |  %ls",
                g_dll_size, g_dll_name.c_str());
        text.top = right.top + dp(82);
        text.bottom = text.top + dp(16);
        draw_text(g, buffer, text, (float)dp(11), 0, COL_MUTED, 0);
    }

    draw_pill(g, right.right - dp(14), right.top + dp(20),
            g_ui.resident ? L"LIVE" : L"READY",
            COL_ACCENT, 88);
}

static void paint_buttons(Gdiplus::Graphics &g, int width) {
    RECT self;
    int pad = dp(22);
    int gap = dp(14);
    RECT text;
    Gdiplus::SolidBrush dot(rgb(COL_RED));
    int pulse = (int)((unsigned)g_anim_tick * 5u % 200u);
    bool blink = (g_anim_tick / 6) % 2 == 0;

    if (pulse > 100) {
        pulse = 200 - pulse;
    }

    /* Execute / re-execute */
    {
        const wchar_t *label = g_ui.busy ? L">>  DEPLOYING ..."
                : (g_ui.resident ? L">>  RE-EXECUTE PAYLOAD"
                                : L">>  EXECUTE PAYLOAD");
        DWORD fill = COL_ACCENT;
        DWORD text_color = COL_ACCENT_DARK;

        if (g_ui.busy || !g_ui.has_target) {
            fill = COL_CARD;
            text_color = COL_MUTED;
        } else if (g_ui.hot == 3) {
            fill = blend(COL_ACCENT, 0xFFFFFF, 30);
        } else {
            fill = blend(COL_ACCENT, 0xFFFFFF, pulse / 8);
        }
        fill_round(g, g_ui.inject_rect, dp(8), fill,
                fill == COL_CARD ? COL_BORDER : blend(fill, 0xFFFFFF, 45));
        text = g_ui.inject_rect;
        draw_text(g, label, text, (float)dp(13), 1, text_color, 1);
    }

    /* Kill switch status card */
    self.left = g_ui.inject_rect.right + gap;
    self.top = g_ui.inject_rect.top;
    self.right = width - pad;
    self.bottom = g_ui.inject_rect.bottom;
    fill_round(g, self, dp(8), COL_CARD, COL_BORDER);

    text = self;
    text.left += dp(16);
    text.right -= dp(16);
    text.top += dp(6);
    text.bottom = text.top + dp(14);
    draw_text(g, L"KILL SWITCH // SELF-DESTRUCT", text, (float)dp(10), 1,
            COL_MUTED, 0);

    text.top = self.top + dp(21);
    text.bottom = text.top + dp(18);
    draw_text(g, g_ui.resident ? L"ARMED  -  RSHIFT + END in game"
                    : L"STANDBY  -  waits for the payload",
            text, (float)dp(12), 0, g_ui.resident ? COL_TEXT : COL_MUTED, 0);

    text.top = self.top + dp(39);
    text.bottom = text.top + dp(14);
    draw_mono(g, L"purge classes and threads, no restart", text,
            (float)dp(9), COL_MUTED);

    if (g_ui.resident && blink) {
        g.FillEllipse(&dot, Gdiplus::RectF((float)(self.right - dp(24)),
                (float)(self.top + dp(11)), (float)dp(6), (float)dp(6)));
    }

    /* Log toggle */
    fill_round(g, g_ui.log_rect, dp(8),
            g_ui.hot == 4 ? COL_CARD_HOT : COL_CARD, COL_BORDER);
    text = g_ui.log_rect;
    draw_text(g, g_ui.log_open ? L"CLOSE  LOG" : L"OPEN  LOG", text,
            (float)dp(11), 1, COL_TEXT, 1);

    /* Console window toggle */
    fill_round(g, g_ui.console_rect, dp(8),
            g_ui.hot == 5 ? COL_CARD_HOT : COL_CARD, COL_BORDER);
    text = g_ui.console_rect;
    draw_text(g, L"CONSOLE", text, (float)dp(11), 1, COL_TEXT, 1);

    /* Status line */
    text = g_ui.console_rect;
    text.left = g_ui.console_rect.right + dp(14);
    text.right = width - pad;
    draw_text(g, g_ui.status, text, (float)dp(11), 0, status_color(), 0);
}

static void paint_log(Gdiplus::Graphics &g, int width) {
    RECT drawer;
    int line_h = dp(15);
    int rows;
    int index;
    int count;

    drawer.left = dp(22);
    drawer.top = dp(310);
    drawer.right = width - dp(22);
    drawer.bottom = drawer.top + dp(138);
    fill_round(g, drawer, dp(8), COL_LOG_BG, COL_BORDER);

    {
        Gdiplus::GraphicsState state = g.Save();
        g.SetClip(Gdiplus::RectF((float)(drawer.left + dp(10)),
                (float)(drawer.top + dp(6)),
                (float)(drawer.right - drawer.left - dp(20)),
                (float)(drawer.bottom - drawer.top - dp(12))));

        rows = (drawer.bottom - drawer.top - dp(12)) / line_h;
        if (rows <= 0) {
            g.Restore(state);
            return;
        }

        EnterCriticalSection(&g_log_lock);
        count = (int)g_log_lines.size();
        index = count - rows;
        if (index < 0) {
            index = 0;
        }
        for (int row = 0; index + row < count; row++) {
            const LogLine &line = g_log_lines[(size_t)(index + row)];
            int y = drawer.top + dp(7) + row * line_h;
            RECT tag;
            RECT body;
            DWORD tag_rgb = COL_MUTED;

            if (line.tag == L"ok") {
                tag_rgb = COL_ACCENT;
            } else if (line.tag == L"err") {
                tag_rgb = COL_RED;
            } else if (line.tag == L"warn" || line.tag == L"wait") {
                tag_rgb = COL_AMBER;
            } else if (line.tag == L"dll") {
                tag_rgb = 0x66D9EF;
            }

            tag.left = drawer.left + dp(10);
            tag.right = tag.left + dp(44);
            tag.top = y;
            tag.bottom = y + line_h;
            draw_mono(g, line.tag, tag, (float)dp(10), tag_rgb);

            body.left = tag.right;
            body.right = drawer.right - dp(10);
            body.top = y;
            body.bottom = y + line_h;
            draw_mono(g, line.text, body, (float)dp(10), 0xB9C0D4);
        }
        LeaveCriticalSection(&g_log_lock);
        g.Restore(state);
    }
}

static void paint_titlebar(Gdiplus::Graphics &g, int width) {
    RECT text;
    int bar = dp(46);
    Gdiplus::Pen pen(rgb(COL_MUTED), 1.2f);
    Gdiplus::Pen close_pen(rgb(g_ui.hot == 2 ? COL_RED : COL_MUTED), 1.4f);
    RECT hot;
    bool blink = (g_anim_tick / 6) % 2 == 0;
    bool glitch = (g_anim_tick % 97) < 2;
    Gdiplus::SolidBrush header(rgb(COL_BG));

    g.FillRectangle(&header, Gdiplus::RectF(0.0f, 0.0f, (float)width,
            (float)bar));
    draw_skull(g, (float)dp(20), (float)(bar / 2 - dp(9)), (float)dp(18),
            g_ui.resident ? COL_ACCENT : COL_MUTED);

    text.left = dp(46);
    text.top = dp(6);
    text.right = dp(116);
    text.bottom = text.top + dp(18);
    if (glitch) {
        draw_text(g, L"NYXWARE", text, (float)dp(14), 1, 0x00D9FF, 0);
        text.left += dp(2);
    }
    draw_text(g, L"NYXWARE", text, (float)dp(14), 1, COL_ACCENT, 0);

    text.left = dp(110);
    text.right = width - dp(150);
    draw_text(g, L"// PAYLOAD", text, (float)dp(14), 1, COL_TEXT, 0);

    text.left = dp(46);
    text.top = dp(24);
    text.bottom = text.top + dp(16);
    {
        wchar_t buffer[160];
        swprintf(buffer, 160,
                L"root@localhost :: hostile payload delivery :: pid 0x%lX",
                (unsigned long)g_ui.pid);
        draw_mono(g, buffer, text, (float)dp(9), COL_MUTED);
    }

    {
        RECT rec;
        rec.top = dp(14);
        rec.bottom = rec.top + dp(16);
        rec.right = width - dp(92);
        rec.left = rec.right - dp(110);
        if (blink) {
            Gdiplus::SolidBrush dot(rgb(g_ui.resident ? COL_ACCENT : COL_MUTED));
            g.FillEllipse(&dot, Gdiplus::RectF((float)rec.left,
                    (float)(rec.top + dp(5)), (float)dp(6), (float)dp(6)));
        }
        rec.left += dp(12);
        draw_mono(g, g_ui.resident ? L"PAYLOAD LIVE" : L"STANDBY", rec,
                (float)dp(10), g_ui.resident ? COL_ACCENT : COL_MUTED);
    }

    {
        Gdiplus::Pen border(rgb(COL_BORDER), 1.0f);
        g.DrawLine(&border, 0.0f, (float)bar, (float)width, (float)bar);
    }

    if (g_ui.hot == 1 || g_ui.hot == 2) {
        hot = g_ui.hot == 1 ? g_ui.min_rect : g_ui.close_rect;
        fill_round(g, hot, dp(6), COL_CARD_HOT, COL_CARD_HOT);
    }

    {
        int x1 = g_ui.min_rect.left + dp(9);
        int x2 = g_ui.min_rect.right - dp(9);
        int y = (g_ui.min_rect.top + g_ui.min_rect.bottom) / 2 + dp(1);
        g.DrawLine(&pen, (float)x1, (float)y, (float)x2, (float)y);
    }

    {
        int x1 = g_ui.close_rect.left + dp(10);
        int x2 = g_ui.close_rect.right - dp(10);
        int y1 = g_ui.close_rect.top + dp(9);
        int y2 = g_ui.close_rect.bottom - dp(9);
        g.DrawLine(&close_pen, (float)x1, (float)y1, (float)x2, (float)y2);
        g.DrawLine(&close_pen, (float)x2, (float)y1, (float)x1, (float)y2);
    }
}

static void paint(HWND hwnd) {
    PAINTSTRUCT ps;
    HDC dc = BeginPaint(hwnd, &ps);
    RECT client;
    int width;
    int height;
    HDC memory;
    HBITMAP bitmap;
    HGDIOBJ old_bitmap;
    HGDIOBJ old_pen;
    HGDIOBJ old_brush;
    HGDIOBJ old_font;

    GetClientRect(hwnd, &client);
    width = client.right - client.left;
    height = client.bottom - client.top;
    if (width <= 0 || height <= 0) {
        EndPaint(hwnd, &ps);
        return;
    }

    memory = CreateCompatibleDC(dc);
    bitmap = CreateCompatibleBitmap(dc, width, height);
    old_bitmap = SelectObject(memory, bitmap);
    old_pen = SelectObject(memory, GetStockObject(NULL_PEN));
    old_brush = SelectObject(memory, GetStockObject(NULL_BRUSH));
    old_font = SelectObject(memory, GetStockObject(DEFAULT_GUI_FONT));

    {
        Gdiplus::Graphics g(memory);
        g.SetSmoothingMode(Gdiplus::SmoothingModeAntiAlias);
        g.SetPixelOffsetMode(Gdiplus::PixelOffsetModeHalf);
        g.SetTextRenderingHint(Gdiplus::TextRenderingHintClearTypeGridFit);
        g.Clear(rgb(COL_BG));
        paint_rain(g, width, height);
        paint_scanlines(g, width, height);

        paint_titlebar(g, width);
        paint_cards(g, width);
        paint_buttons(g, width);
        if (g_ui.log_open) {
            paint_log(g, width);
        }

        {
            Gdiplus::Pen border(rgb(COL_BORDER), 1.0f);
            g.DrawRectangle(&border, Gdiplus::RectF(0.5f, 0.5f,
                    (float)width - 1.0f, (float)height - 1.0f));
        }
    }

    BitBlt(dc, 0, 0, width, height, memory, 0, 0, SRCCOPY);

    SelectObject(memory, old_font);
    SelectObject(memory, old_brush);
    SelectObject(memory, old_pen);
    SelectObject(memory, old_bitmap);
    DeleteObject(bitmap);
    DeleteDC(memory);
    EndPaint(hwnd, &ps);
}

static bool point_in(const RECT &rect, int x, int y) {
    return x >= rect.left && x < rect.right && y >= rect.top
            && y < rect.bottom;
}

static void set_status(const std::wstring &text, int kind) {
    g_ui.status = text;
    g_ui.status_kind = kind;
}

struct InjectJob {
    DWORD pid;
    std::wstring dll;
};

static DWORD WINAPI inject_job_thread(LPVOID parameter) {
    InjectJob *job = (InjectJob *)parameter;
    std::wstring error;
    int result = deploy_payload(job->pid, job->dll, &error);

    EnterCriticalSection(&g_log_lock);
    g_job_error = error;
    LeaveCriticalSection(&g_log_lock);

    if (g_hwnd != NULL) {
        PostMessageW(g_hwnd, UI_WM_INJECT_DONE, (WPARAM)result, 0);
    }
    delete job;
    return 0;
}

static void start_inject(void) {
    HANDLE thread;

    if (g_ui.busy || !g_ui.has_target) {
        return;
    }
    g_ui.busy = true;
    set_status(L"EXECUTING // mapping payload into pid "
                    + std::to_wstring((unsigned long)g_ui.pid) + L" ...", 3);
    EnterCriticalSection(&g_log_lock);
    g_job_error.clear();
    LeaveCriticalSection(&g_log_lock);

    InjectJob *job = new InjectJob;
    job->pid = g_ui.pid;
    job->dll = g_dll_path;
    thread = CreateThread(NULL, 0, inject_job_thread, job, 0, NULL);
    if (thread == NULL) {
        delete job;
        g_ui.busy = false;
        set_status(L"could not start the injector thread", 2);
    } else {
        CloseHandle(thread);
    }
    InvalidateRect(g_hwnd, NULL, FALSE);
}

static void toggle_log(void) {
    g_ui.log_open = !g_ui.log_open;
    apply_size();
}

static LRESULT CALLBACK window_proc(HWND hwnd, UINT message, WPARAM wparam,
        LPARAM lparam) {
    switch (message) {
    case WM_CREATE:
        g_hwnd = hwnd;
        g_ui.scale = dpi_scale(hwnd);
        layout(hwnd);
        SetTimer(hwnd, 1, 55, NULL);
        return 0;

    case WM_TIMER: {
        RECT client;
        GetClientRect(hwnd, &client);
        rain_step(client.bottom);
        if (!IsIconic(hwnd)) {
            InvalidateRect(hwnd, NULL, FALSE);
        }
        return 0;
    }

    case WM_PAINT:
        paint(hwnd);
        return 0;

    case WM_ERASEBKGND:
        return 1;

    case WM_MOUSEMOVE: {
        int x = (int)(short)LOWORD(lparam);
        int y = (int)(short)HIWORD(lparam);
        int hot = 0;
        TRACKMOUSEEVENT track;

        if (point_in(g_ui.close_rect, x, y)) {
            hot = 2;
        } else if (point_in(g_ui.min_rect, x, y)) {
            hot = 1;
        } else if (point_in(g_ui.inject_rect, x, y)) {
            hot = 3;
        } else if (point_in(g_ui.log_rect, x, y)) {
            hot = 4;
        } else if (point_in(g_ui.console_rect, x, y)) {
            hot = 5;
        }
        if (hot != g_ui.hot) {
            g_ui.hot = hot;
            InvalidateRect(hwnd, NULL, FALSE);
        }
        memset(&track, 0, sizeof(track));
        track.cbSize = sizeof(track);
        track.dwFlags = TME_LEAVE;
        track.hwndTrack = hwnd;
        TrackMouseEvent(&track);
        return 0;
    }

    case WM_MOUSELEAVE:
        if (g_ui.hot != 0) {
            g_ui.hot = 0;
            InvalidateRect(hwnd, NULL, FALSE);
        }
        return 0;

    case WM_SETCURSOR:
        if (g_ui.hot == 1 || g_ui.hot == 2 || g_ui.hot == 3 || g_ui.hot == 4
                || g_ui.hot == 5) {
            SetCursor(LoadCursorW(NULL, IDC_HAND));
            return TRUE;
        }
        break;

    case WM_LBUTTONDOWN: {
        int x = (int)(short)LOWORD(lparam);
        int y = (int)(short)HIWORD(lparam);

        if (point_in(g_ui.close_rect, x, y)) {
            DestroyWindow(hwnd);
            return 0;
        }
        if (point_in(g_ui.min_rect, x, y)) {
            ShowWindow(hwnd, SW_MINIMIZE);
            return 0;
        }
        if (point_in(g_ui.inject_rect, x, y)) {
            start_inject();
            return 0;
        }
        if (point_in(g_ui.log_rect, x, y)) {
            toggle_log();
            return 0;
        }
        if (point_in(g_ui.console_rect, x, y)) {
            show_console_window();
            return 0;
        }
        if (y < dp(46)) {
            ReleaseCapture();
            SendMessageW(hwnd, WM_NCLBUTTONDOWN, HTCAPTION, 0);
            return 0;
        }
        return 0;
    }

    case WM_KEYDOWN:
        if (wparam == VK_ESCAPE) {
            DestroyWindow(hwnd);
            return 0;
        }
        break;

    case UI_WM_INJECT_DONE: {
        int result = (int)wparam;
        std::wstring error;
        EnterCriticalSection(&g_log_lock);
        error = g_job_error;
        LeaveCriticalSection(&g_log_lock);

        g_ui.busy = false;
        if (result == 1) {
            g_ui.resident = true;
            set_status(L"payload live - java bootstrap owns the game thread", 1);
        } else if (result == 2) {
            g_ui.resident = true;
            set_status(L"already resident - no second bootstrap", 1);
        } else {
            std::wstring text = L"INJECTION FAILED";
            if (!error.empty()) {
                text += L" - " + trim_for_display(error, 110);
            }
            set_status(text, 2);
            if (!g_ui.log_open) {
                g_ui.log_open = true;
                apply_size();
                return 0;
            }
        }
        InvalidateRect(hwnd, NULL, FALSE);
        return 0;
    }

    case WM_DESTROY:
        KillTimer(hwnd, 1);
        g_hwnd = NULL;
        PostQuitMessage(0);
        return 0;

    default:
        break;
    }
    return DefWindowProcW(hwnd, message, wparam, lparam);
}

static void style_window(HWND hwnd) {
    BOOL dark = TRUE;
    int preference = 2; /* DWMWCP_ROUND */
    DwmSetWindowAttribute(hwnd, 20 /* DWMWA_USE_IMMERSIVE_DARK_MODE */,
            &dark, sizeof(dark));
    DwmSetWindowAttribute(hwnd, 33 /* DWMWA_WINDOW_CORNER_PREFERENCE */,
            &preference, sizeof(preference));
}

static void center_window(HWND hwnd) {
    RECT screen;
    int width = client_width();
    int height = client_height();
    int x;
    int y;

    if (!SystemParametersInfoW(SPI_GETWORKAREA, 0, &screen, 0)) {
        return;
    }
    x = screen.left + ((screen.right - screen.left) - width) / 2;
    y = screen.top + ((screen.bottom - screen.top) - height) / 2;
    SetWindowPos(hwnd, NULL, x, y, width, height,
            SWP_NOZORDER | SWP_NOACTIVATE);
}

static int run_gui(void) {
    Gdiplus::GdiplusStartupInput input;
    ULONG_PTR token = 0;
    WNDCLASSEXW wc;
    MSG message;
    HWND hwnd;
    HICON icon;

    if (Gdiplus::GdiplusStartup(&token, &input, NULL) != Gdiplus::Ok) {
        log_line(L"err", L"GDI+ could not start; the window was not opened");
        return 1;
    }

    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.style = CS_HREDRAW | CS_VREDRAW | CS_DBLCLKS;
    wc.lpfnWndProc = window_proc;
    wc.hInstance = GetModuleHandleW(NULL);
    wc.hCursor = LoadCursorW(NULL, IDC_ARROW);
    wc.lpszClassName = L"NyxwareInjectorWindow";
    icon = LoadIconW(NULL, IDI_APPLICATION);
    wc.hIcon = icon;
    wc.hIconSm = icon;
    RegisterClassExW(&wc);

    g_ui.scale = 1.0f;
    hwnd = CreateWindowExW(WS_EX_APPWINDOW, wc.lpszClassName,
            L"NYXWARE // PAYLOAD DELIVERY", WS_POPUP | WS_CLIPCHILDREN,
            CW_USEDEFAULT, CW_USEDEFAULT, client_width(), client_height(),
            NULL, NULL, wc.hInstance, NULL);
    if (hwnd == NULL) {
        log_line(L"err", L"CreateWindowExW failed; the window was not opened");
        Gdiplus::GdiplusShutdown(token);
        return 1;
    }

    style_window(hwnd);
    g_ui.scale = dpi_scale(hwnd);
    center_window(hwnd);
    ShowWindow(hwnd, SW_SHOW);
    UpdateWindow(hwnd);
    /* The first ShowWindow call obeys STARTUPINFO (a launcher can pass
     * SW_SHOWMINNOACTIVE); a second call always uses the requested state. */
    ShowWindow(hwnd, SW_SHOWNORMAL);

    while (GetMessageW(&message, NULL, 0, 0)) {
        TranslateMessage(&message);
        DispatchMessageW(&message);
    }

    Gdiplus::GdiplusShutdown(token);
    return 0;
}

/* ------------------------------------------------------------------------- */
/* Entry point                                                               */
/* ------------------------------------------------------------------------- */

int wmain(int argc, wchar_t **argv) {
    bool owns_console;
    int code;
    int pid = 0;
    bool have_pid = false;
    bool help = false;
    bool no_gui = false;
    bool list_only = false;

    enable_dpi_awareness();
    InitializeCriticalSection(&g_log_lock);
    ui_init();
    owns_console = console_is_owned();

    for (int index = 1; index < argc; index++) {
        std::wstring argument = argv[index];
        if (argument == L"--help" || argument == L"-h"
                || argument == L"/?") {
            help = true;
        }
        if (argument == L"--no-gui") {
            no_gui = true;
        }
        if (argument == L"--list" || argument == L"-l") {
            list_only = true;
        }
    }

    if (help) {
        print_usage();
        if (owns_console) {
            console_hold();
        }
        DeleteCriticalSection(&g_log_lock);
        return 0;
    }

    code = boot(argc, argv, &pid, &have_pid);
    if (code == 100) {
        print_usage();
        if (owns_console) {
            console_hold();
        }
        DeleteCriticalSection(&g_log_lock);
        return 0;
    }

    if (list_only) {
        DeleteCriticalSection(&g_log_lock);
        return code;
    }

    if (code != 0 || !g_boot_succeeded) {
        if (owns_console) {
            console_hold();
        }
        DeleteCriticalSection(&g_log_lock);
        return code == 0 ? 1 : code;
    }

    g_ui.has_target = have_pid;
    g_ui.pid = (DWORD)pid;
    g_ui.resident = true;
    g_ui.hot = 0;
    g_ui.busy = false;
    g_ui.log_open = false;
    g_ui.status_kind = 1;
    g_ui.scale = 1.0f;

    {
        std::vector<Candidate> candidates = enumerate_java_processes();
        for (size_t index = 0; index < candidates.size(); index++) {
            if (candidates[index].pid == (DWORD)pid) {
                g_ui.exe_name = candidates[index].exe_name;
                g_ui.title = trim_for_display(candidates[index].title, 60);
                break;
            }
        }
    }
    if (g_ui.exe_name.empty()) {
        g_ui.exe_name = L"javaw.exe";
    }
    set_status(L"payload live - bootstrap owns the game thread", 1);

    if (no_gui) {
        DeleteCriticalSection(&g_log_lock);
        return 0;
    }

    /* The job is done: drop the console, raise the window. */
    {
        HWND console = GetConsoleWindow();
        if (console != NULL) {
            g_console_visible = false;
            ShowWindow(console, SW_HIDE);
        }
    }

    code = run_gui();
    DeleteCriticalSection(&g_log_lock);
    return code;
}
