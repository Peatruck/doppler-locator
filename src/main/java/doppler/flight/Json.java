package doppler.flight;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Small JSON reader, so that the project needs no libraries. Gives Map, List, String, Double, Boolean or null. */
final class Json {
    /** Returned by {@link #peek} at the end of the text. */
    private static final int END = 0;
    private static final String ENDS_OF_LITERAL = ",]}: \t\r\n";
    private static final int UNICODE_ESCAPE_DIGITS = 4;
    private static final int HEXADECIMAL = 16;

    private final byte[] text;
    private int position;

    private Json(byte[] text) {
        this.text = text;
    }

    static Object parse(byte[] utf8) {
        Json reader = new Json(utf8);
        Object value = reader.readValue();
        if (reader.peek() != END) {
            throw reader.syntaxError();
        }
        return value;
    }

    private IllegalArgumentException syntaxError() {
        return new IllegalArgumentException("Bad JSON at byte " + position);
    }

    /** The next character that is not blank, without moving past it. */
    private int peek() {
        while (position < text.length && text[position] <= ' ' && text[position] >= 0) {
            position++;
        }
        return position < text.length ? text[position] : END;
    }

    private boolean skipIfNext(char wanted) {
        if (peek() != wanted) {
            return false;
        }
        position++;
        return true;
    }

    private void require(char wanted) {
        if (!skipIfNext(wanted)) {
            throw syntaxError();
        }
    }

    private Object readValue() {
        return switch (peek()) {
            case '{' -> readObject();
            case '[' -> readArray();
            case '"' -> readString();
            default -> readLiteral();
        };
    }

    private Map<String, Object> readObject() {
        require('{');
        Map<String, Object> members = new HashMap<>();
        if (skipIfNext('}')) {
            return members;
        }
        do {
            if (peek() != '"') {
                throw syntaxError();
            }
            String name = readString();
            require(':');
            members.put(name, readValue());
        } while (skipIfNext(','));
        require('}');
        return members;
    }

    private List<Object> readArray() {
        require('[');
        List<Object> items = new ArrayList<>();
        if (skipIfNext(']')) {
            return items;
        }
        do {
            items.add(readValue());
        } while (skipIfNext(','));
        require(']');
        return items;
    }

    private Object readLiteral() {
        int start = position;
        while (position < text.length && ENDS_OF_LITERAL.indexOf(text[position]) < 0) {
            position++;
        }
        String literal = new String(text, start, position - start, StandardCharsets.US_ASCII);
        return switch (literal) {
            case "null" -> null;
            case "true" -> true;
            case "false" -> false;
            default -> parseNumber(literal);
        };
    }

    private Double parseNumber(String literal) {
        try {
            return Double.valueOf(literal);
        } catch (NumberFormatException e) {
            throw syntaxError();
        }
    }

    private String readString() {
        require('"');
        int start = position;
        while (position < text.length && text[position] != '"') {
            position += text[position] == '\\' ? 2 : 1;
        }
        if (position >= text.length) {
            throw syntaxError();
        }
        String raw = new String(text, start, position - start, StandardCharsets.UTF_8);
        position++;
        return raw.indexOf('\\') < 0 ? raw : unescape(raw);
    }

    private static String unescape(String raw) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char character = raw.charAt(i);
            if (character != '\\') {
                result.append(character);
                continue;
            }
            char escaped = raw.charAt(++i);
            switch (escaped) {
                case 'n' -> result.append('\n');
                case 't' -> result.append('\t');
                case 'r' -> result.append('\r');
                case 'b' -> result.append('\b');
                case 'f' -> result.append('\f');
                case 'u' -> {
                    String digits = raw.substring(i + 1, i + 1 + UNICODE_ESCAPE_DIGITS);
                    result.append((char) Integer.parseInt(digits, HEXADECIMAL));
                    i += UNICODE_ESCAPE_DIGITS;
                }
                default -> result.append(escaped);
            }
        }
        return result.toString();
    }
}
