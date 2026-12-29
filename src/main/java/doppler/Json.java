package doppler;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Small JSON reader: Map, List, String, Double, Boolean or null. */
final class Json {
    private final byte[] b;
    private int i;

    private Json(byte[] b) { this.b = b; }

    static Object parse(byte[] utf8) {
        Json j = new Json(utf8);
        Object v = j.value();
        if (j.peek() != 0) throw j.bad();
        return v;
    }

    private IllegalArgumentException bad() { return new IllegalArgumentException("Bad JSON at byte " + i); }

    private int peek() {
        while (i < b.length && b[i] <= ' ' && b[i] >= 0) i++;
        return i < b.length ? b[i] : 0;
    }

    private boolean take(char c) {
        if (peek() != c) return false;
        i++;
        return true;
    }

    private Object value() {
        int c = peek();
        if (c == '{') {
            i++;
            Map<String, Object> m = new HashMap<>();
            if (take('}')) return m;
            do {
                if (peek() != '"') throw bad();
                String k = string();
                if (!take(':')) throw bad();
                m.put(k, value());
            } while (take(','));
            if (!take('}')) throw bad();
            return m;
        }
        if (c == '[') {
            i++;
            List<Object> a = new ArrayList<>();
            if (take(']')) return a;
            do a.add(value()); while (take(','));
            if (!take(']')) throw bad();
            return a;
        }
        if (c == '"') return string();
        int s = i;
        while (i < b.length && ",]}: \t\r\n".indexOf(b[i]) < 0) i++;
        String w = new String(b, s, i - s, StandardCharsets.US_ASCII);
        return switch (w) {
            case "null" -> null;
            case "true" -> true;
            case "false" -> false;
            default -> {
                try { yield Double.valueOf(w); } catch (NumberFormatException e) { throw bad(); }
            }
        };
    }

    private String string() {
        int s = ++i;
        while (i < b.length && b[i] != '"') i += b[i] == '\\' ? 2 : 1;
        if (i >= b.length) throw bad();
        String raw = new String(b, s, i++ - s, StandardCharsets.UTF_8);
        if (raw.indexOf('\\') < 0) return raw;
        StringBuilder o = new StringBuilder();
        for (int k = 0; k < raw.length(); k++) {
            char c = raw.charAt(k);
            if (c != '\\') { o.append(c); continue; }
            c = raw.charAt(++k);
            switch (c) {
                case 'n' -> o.append('\n');
                case 't' -> o.append('\t');
                case 'r' -> o.append('\r');
                case 'b' -> o.append('\b');
                case 'f' -> o.append('\f');
                case 'u' -> { o.append((char) Integer.parseInt(raw.substring(k + 1, k + 5), 16)); k += 4; }
                default -> o.append(c);
            }
        }
        return o.toString();
    }
}