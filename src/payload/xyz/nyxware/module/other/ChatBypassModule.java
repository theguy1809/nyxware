package xyz.nyxware.module.other;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C01PacketChatMessage;
import xyz.nyxware.module.Category;
import xyz.nyxware.module.Module;
import xyz.nyxware.module.ModuleManager;
import xyz.nyxware.module.setting.ButtonSetting;

/**
 * Chat Bypass. Replaces common letters in outgoing chat with look-alike
 * characters, so simple word filters on the server do not match the word.
 * Commands (messages that start with '/') are never changed.
 *
 * With "Only filter known words" on, only a small list of usually blocked
 * words is changed. With it off, every word with a matching letter is changed.
 */
public class ChatBypassModule extends Module {
    public static ButtonSetting onlyKnownWords;

    private static final Map<Character, Character> LOOKALIKE = new HashMap<Character, Character>();
    private static final Set<String> KNOWN = new HashSet<String>();
    private static Field messageField;
    private static boolean fieldChecked;

    static {
        LOOKALIKE.put('a', '\u0430'); // a -> Cyrillic a
        LOOKALIKE.put('c', '\u0441'); // c -> Cyrillic es
        LOOKALIKE.put('e', '\u0435');
        LOOKALIKE.put('i', '\u0456');
        LOOKALIKE.put('k', '\u043a');
        LOOKALIKE.put('o', '\u043e');
        LOOKALIKE.put('p', '\u0440');
        LOOKALIKE.put('x', '\u0445');
        LOOKALIKE.put('y', '\u0443');

        String[] words = {
                "bad", "cheat", "cheats", "cheater", "hack", "hacks", "hacker", "hacked",
                "client", "buy", "sell", "trade", "shop", "store", "free", "money",
                "discord", "http", "www", "com", "net", "org", "giveaway", "keys",
                "noob", "ez", "lol", "idiot", "stupid"
        };
        for (String word : words) {
            KNOWN.add(word);
        }
    }

    public ChatBypassModule(int key) {
        super("Chat Bypass", Category.other, key);
    }

    @Override
    public void link() {
        onlyKnownWords = (ButtonSetting) ModuleManager.setting(this, "Only filter known words");
    }

    @Override
    public boolean onSendPacket(Packet<?> packet) {
        if (!(packet instanceof C01PacketChatMessage)) {
            return true;
        }
        C01PacketChatMessage chat = (C01PacketChatMessage) packet;
        String message = chat.func_149439_c();
        if (message == null || message.isEmpty() || message.charAt(0) == '/') {
            return true;
        }
        String changed = transform(message);
        if (!changed.equals(message)) {
            setMessage(chat, changed);
        }
        return true;
    }

    private static String transform(String message) {
        boolean knownOnly = onlyKnownWords != null && onlyKnownWords.isToggled();
        StringBuilder out = new StringBuilder(message.length());
        int i = 0;
        while (i < message.length()) {
            int start = i;
            while (i < message.length() && !Character.isWhitespace(message.charAt(i))) {
                ++i;
            }
            String token = message.substring(start, i);
            out.append(transformWord(token, knownOnly));
            if (i < message.length()) {
                out.append(message.charAt(i));
                ++i;
            }
        }
        return out.toString();
    }

    private static String transformWord(String token, boolean knownOnly) {
        int from = 0;
        int to = token.length();
        while (from < to && !Character.isLetter(token.charAt(from))) {
            ++from;
        }
        while (to > from && !Character.isLetter(token.charAt(to - 1))) {
            --to;
        }
        if (to - from < 2) {
            return token;
        }
        String core = token.substring(from, to);
        if (knownOnly && !KNOWN.contains(core.toLowerCase(Locale.ROOT))) {
            return token;
        }
        StringBuilder out = new StringBuilder(token);
        boolean changed = false;
        for (int i = from; i < to; ++i) {
            Character replacement = LOOKALIKE.get(Character.toLowerCase(token.charAt(i)));
            if (replacement == null) {
                continue;
            }
            boolean upper = Character.isUpperCase(token.charAt(i));
            out.setCharAt(i, upper ? Character.toUpperCase(replacement.charValue())
                    : replacement.charValue());
            changed = true;
        }
        return changed ? out.toString() : token;
    }

    private static void setMessage(C01PacketChatMessage packet, String value) {
        try {
            if (!fieldChecked) {
                fieldChecked = true;
                for (Field field : C01PacketChatMessage.class.getDeclaredFields()) {
                    if (field.getType() == String.class) {
                        field.setAccessible(true);
                        messageField = field;
                        break;
                    }
                }
            }
            if (messageField != null) {
                messageField.set(packet, value);
            }
        } catch (Throwable ignored) {
            // Leave the packet as it was if the game field cannot be set.
        }
    }
}
