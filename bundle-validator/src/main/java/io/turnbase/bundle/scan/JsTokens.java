package io.turnbase.bundle.scan;

import java.util.Arrays;
import java.util.Set;

/**
 * A JavaScript file as a flat list of tokens, which is all the scan rules need. Reading takes one
 * pass, uses no recursion and builds no syntax tree, so a hostile file can neither exhaust the
 * stack nor take more than linear time. Comments are left out.
 *
 * <p>Whether a slash divides or starts a pattern cannot always be decided without a full parser.
 * The usual shortcut is used: it depends on the token before it, on what stood before a matching
 * parenthesis, and on whether a brace closed a block or a value.
 */
final class JsTokens {

  /** The kinds of token. */
  enum Type {
    /** A name or a keyword, with escapes decoded. */
    NAME,
    /** A number. */
    NUMBER,
    /** The content of a string, or one piece of a template, with escapes decoded. */
    TEXT,
    /** A regular expression literal. */
    PATTERN,
    /** One operator or bracket. */
    SIGN
  }

  /** The file is not JavaScript this reader understands. */
  static final class UnreadableException extends Exception {
    private static final long serialVersionUID = 1L;
    private final int line;

    UnreadableException(String message, int line) {
      super(message);
      this.line = line;
    }

    int line() {
      return line;
    }
  }

  private static final Type[] TYPES = Type.values();

  private static final Set<String> BEFORE_VALUE =
      Set.of(
          "return",
          "typeof",
          "instanceof",
          "in",
          "of",
          "new",
          "delete",
          "void",
          "throw",
          "case",
          "do",
          "else",
          "yield",
          "await",
          "default",
          "extends");
  private static final Set<String> BEFORE_CONDITION = Set.of("if", "while", "for", "with");

  private static final byte OPEN_BLOCK = 0;
  private static final byte OPEN_VALUE = 1;
  private static final byte OPEN_CONDITION = 2;
  private static final byte OPEN_TEMPLATE = 3;

  private final String source;
  private byte[] types = new byte[1024];
  private int[] starts = new int[1024];
  private int[] ends = new int[1024];
  private int[] lines = new int[1024];
  private int size;

  private byte[] open = new byte[64];
  private int depth;
  private int position;
  private int line = 1;
  private boolean valueBefore;

  private JsTokens(String source) {
    this.source = source;
  }

  static JsTokens read(String source) throws UnreadableException {
    JsTokens tokens = new JsTokens(source);
    tokens.readAll();
    return tokens;
  }

  int size() {
    return size;
  }

  Type type(int index) {
    return TYPES[types[index]];
  }

  /** The token's text; for {@link Type#TEXT} the content, decoded. */
  String text(int index) {
    String raw = source.substring(starts[index], ends[index]);
    Type type = type(index);
    return (type == Type.TEXT || type == Type.NAME) && raw.indexOf('\\') >= 0 ? decode(raw) : raw;
  }

  /** The token as written, without quotes and with its escapes. */
  String raw(int index) {
    return source.substring(starts[index], ends[index]);
  }

  int length(int index) {
    return ends[index] - starts[index];
  }

  int line(int index) {
    return lines[index];
  }

  boolean is(int index, Type type, String text) {
    return index >= 0 && index < size && type(index) == type && text(index).equals(text);
  }

  boolean isSign(int index, char sign) {
    return index >= 0
        && index < size
        && types[index] == Type.SIGN.ordinal()
        && length(index) == 1
        && source.charAt(starts[index]) == sign;
  }

  private void readAll() throws UnreadableException {
    if (source.startsWith("#!")) {
      skipLine();
    } else if (source.startsWith("\uFEFF")) {
      position = 1;
    }
    while (position < source.length()) {
      char c = source.charAt(position);
      if (c == '\n') {
        line++;
        position++;
      } else if (c <= ' ' && c != '\t' && c != '\r' && c != '\f' && c != 0x0B && c != ' ') {
        throw unreadable("a control character");
      } else if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF') {
        position++;
      } else if (c == '/' && next('/')) {
        skipLine();
      } else if (c == '/' && next('*')) {
        skipBlockComment();
      } else if (Character.isJavaIdentifierStart(c) || c == '\\' || Character.isSurrogate(c)) {
        readName();
      } else if (isDigit(c)
          || (c == '.' && position + 1 < source.length() && isDigit(source.charAt(position + 1)))) {
        readNumber();
      } else if (c == '"' || c == '\'') {
        readString(c);
      } else if (c == '`') {
        position++;
        readTemplate();
      } else if (c == '/' && !valueBefore) {
        readPattern();
      } else {
        readSign(c);
      }
    }
    for (int i = 0; i < depth; i++) {
      if (open[i] == OPEN_TEMPLATE) {
        throw unreadable("a template that is never closed");
      }
    }
  }

  private boolean next(char c) {
    return position + 1 < source.length() && source.charAt(position + 1) == c;
  }

  private static boolean isDigit(char c) {
    return c >= '0' && c <= '9';
  }

  private void skipLine() {
    int end = source.indexOf('\n', position);
    position = end < 0 ? source.length() : end;
  }

  private void skipBlockComment() throws UnreadableException {
    int end = source.indexOf("*/", position + 2);
    if (end < 0) {
      throw unreadable("a comment that is never closed");
    }
    for (int i = position; i < end; i++) {
      if (source.charAt(i) == '\n') {
        line++;
      }
    }
    position = end + 2;
  }

  private void readName() throws UnreadableException {
    int start = position;
    while (position < source.length()) {
      char c = source.charAt(position);
      if (c == '\\') {
        if (!next('u')) {
          throw unreadable("a stray backslash");
        }
        position += 2;
        if (position < source.length() && source.charAt(position) == '{') {
          int end = source.indexOf('}', position);
          if (end < 0 || end - position > 8) {
            throw unreadable("a broken escape");
          }
          position = end + 1;
        }
      } else if ((Character.isJavaIdentifierPart(c) && c > ' ') || Character.isSurrogate(c)) {
        position++;
      } else {
        break;
      }
    }
    add(Type.NAME, start, position, line);
    boolean member = size > 1 && isSign(size - 2, '.');
    valueBefore = member || !BEFORE_VALUE.contains(text(size - 1));
  }

  private void readNumber() {
    int start = position;
    while (position < source.length()) {
      char c = source.charAt(position);
      boolean exponentSign =
          (c == '+' || c == '-')
              && (source.charAt(position - 1) == 'e' || source.charAt(position - 1) == 'E')
              && !source.startsWith("0x", start)
              && !source.startsWith("0X", start);
      if (!exponentSign && c != '.' && c != '_' && !Character.isLetterOrDigit(c)) {
        break;
      }
      position++;
    }
    add(Type.NUMBER, start, position, line);
    valueBefore = true;
  }

  private void readString(char quote) throws UnreadableException {
    int start = ++position;
    int startLine = line;
    while (true) {
      if (position >= source.length() || source.charAt(position) == '\n') {
        throw unreadable("a string that is never closed");
      }
      char c = source.charAt(position);
      if (c == quote) {
        break;
      }
      if (c == '\\') {
        position++;
        if (position < source.length() && source.charAt(position) == '\r' && next('\n')) {
          position++;
        }
        if (position < source.length() && source.charAt(position) == '\n') {
          line++;
        }
      }
      position++;
    }
    add(Type.TEXT, start, position, startLine);
    position++;
    valueBefore = true;
  }

  /** Reads from after a backtick, or after the brace that ends an insertion, to the next one. */
  private void readTemplate() throws UnreadableException {
    int start = position;
    int startLine = line;
    while (position < source.length()) {
      char c = source.charAt(position);
      if (c == '`') {
        add(Type.TEXT, start, position, startLine);
        position++;
        valueBefore = true;
        return;
      }
      if (c == '$' && next('{')) {
        add(Type.TEXT, start, position, startLine);
        position += 2;
        push(OPEN_TEMPLATE);
        valueBefore = false;
        return;
      }
      if (c == '\\' && position + 1 < source.length()) {
        position++;
        c = source.charAt(position);
      }
      if (c == '\n') {
        line++;
      }
      position++;
    }
    throw unreadable("a template that is never closed");
  }

  private void readPattern() throws UnreadableException {
    int start = position++;
    boolean set = false;
    while (true) {
      if (position >= source.length() || source.charAt(position) == '\n') {
        throw unreadable("a regular expression that is never closed");
      }
      char c = source.charAt(position);
      if (c == '\\') {
        position++;
      } else if (c == '[') {
        set = true;
      } else if (c == ']') {
        set = false;
      } else if (c == '/' && !set) {
        break;
      }
      position++;
    }
    position++;
    while (position < source.length() && Character.isLetter(source.charAt(position))) {
      position++;
    }
    add(Type.PATTERN, start, position, line);
    valueBefore = true;
  }

  private void readSign(char c) throws UnreadableException {
    if ("{}()[];,<>+-*/%&|^!~?:=.@#".indexOf(c) < 0) {
      throw unreadable("the character '" + c + "'");
    }
    if (c == '}' && depth > 0 && open[depth - 1] == OPEN_TEMPLATE) {
      depth--;
      position++;
      readTemplate();
      return;
    }
    boolean valueAfter = false;
    switch (c) {
      case '(' ->
          push(
              size > 0 && types[size - 1] == Type.NAME.ordinal() && afterCondition()
                  ? OPEN_CONDITION
                  : OPEN_VALUE);
      case '[' -> push(OPEN_VALUE);
      case '{' -> push(startsValue() ? OPEN_VALUE : OPEN_BLOCK);
      case ')', ']', '}' -> valueAfter = depth == 0 || open[--depth] == OPEN_VALUE;
      case '+', '-' -> valueAfter = valueBefore && twice(c);
      default -> {}
    }
    add(Type.SIGN, position, position + 1, line);
    position++;
    valueBefore = valueAfter;
    if ((c == '+' || c == '-') && valueAfter) {
      add(Type.SIGN, position, position + 1, line);
      position++;
    }
  }

  private boolean twice(char c) {
    return next(c);
  }

  private boolean afterCondition() {
    return BEFORE_CONDITION.contains(text(size - 1)) && !(size > 1 && isSign(size - 2, '.'));
  }

  /** Whether a brace here starts an object rather than a block. */
  private boolean startsValue() {
    if (size == 0) {
      return false;
    }
    if (types[size - 1] == Type.NAME.ordinal()) {
      String name = text(size - 1);
      return BEFORE_VALUE.contains(name) && !name.equals("do") && !name.equals("else");
    }
    if (types[size - 1] != Type.SIGN.ordinal()) {
      return false;
    }
    char before = source.charAt(starts[size - 1]);
    if (before == '>' && size > 1 && isSign(size - 2, '=') && ends[size - 2] == starts[size - 1]) {
      return false;
    }
    return "(,=:[!&|?+-*%<>~^".indexOf(before) >= 0;
  }

  private void push(byte kind) {
    if (depth == open.length) {
      open = Arrays.copyOf(open, depth * 2);
    }
    open[depth++] = kind;
  }

  private void add(Type type, int start, int end, int atLine) {
    if (size == types.length) {
      int length = size * 2;
      types = Arrays.copyOf(types, length);
      starts = Arrays.copyOf(starts, length);
      ends = Arrays.copyOf(ends, length);
      lines = Arrays.copyOf(lines, length);
    }
    types[size] = (byte) type.ordinal();
    starts[size] = start;
    ends[size] = end;
    lines[size] = atLine;
    size++;
  }

  private UnreadableException unreadable(String what) {
    return new UnreadableException(what, line);
  }

  private static String decode(String raw) {
    StringBuilder out = new StringBuilder(raw.length());
    int i = 0;
    while (i < raw.length()) {
      char c = raw.charAt(i++);
      if (c != '\\' || i == raw.length()) {
        out.append(c);
        continue;
      }
      char kind = raw.charAt(i++);
      switch (kind) {
        case 'n' -> out.append('\n');
        case 't' -> out.append('\t');
        case 'r' -> out.append('\r');
        case 'b' -> out.append('\b');
        case 'f' -> out.append('\f');
        case 'v' -> out.append((char) 0x0B);
        case '0' -> out.append((char) 0);
        case '\n', '\r' -> {}
        case 'x' -> i = decodeHex(raw, i, Math.min(raw.length(), i + 2), out);
        case 'u' -> {
          if (i < raw.length() && raw.charAt(i) == '{') {
            int end = raw.indexOf('}', i);
            end = end < 0 ? raw.length() : end;
            decodeHex(raw, i + 1, end, out);
            i = Math.min(raw.length(), end + 1);
          } else {
            i = decodeHex(raw, i, Math.min(raw.length(), i + 4), out);
          }
        }
        default -> out.append(kind);
      }
    }
    return out.toString();
  }

  private static int decodeHex(String raw, int from, int to, StringBuilder out) {
    int value = 0;
    for (int i = from; i < to; i++) {
      int digit = Character.digit(raw.charAt(i), 16);
      if (digit < 0 || value > Character.MAX_CODE_POINT) {
        return from;
      }
      value = value * 16 + digit;
    }
    if (value <= Character.MAX_CODE_POINT) {
      out.appendCodePoint(value);
    }
    return to;
  }
}
