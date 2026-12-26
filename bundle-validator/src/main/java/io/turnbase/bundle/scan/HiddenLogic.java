package io.turnbase.bundle.scan;

import io.turnbase.bundle.scan.JsTokens.Type;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Looks for the marks obfuscators leave: scrambled names, escaped or encoded text and order. */
final class HiddenLogic {

  private static final Pattern SCRAMBLED_NAME = Pattern.compile("_0x[0-9a-f]{3,}");

  /**
   * An escape for a printable ASCII character, which nobody needs. Letters of other alphabets are
   * escaped in honest code too.
   */
  private static final Pattern ESCAPE =
      Pattern.compile("\\\\(?:x|u00|u\\{0{0,4})[2-7][0-9a-fA-F]}?");

  private final int scrambledNames;
  private final double escapedShare;
  private final int escapedMinChars;
  private final int encodedTextChars;
  private final double encodedTextEntropy;

  HiddenLogic(ScanRules rules) {
    scrambledNames = rules.at("/frontend/hidden/scrambledNames").intValue();
    escapedShare = rules.at("/frontend/hidden/escapedShare").doubleValue();
    escapedMinChars = rules.at("/frontend/hidden/escapedMinChars").intValue();
    encodedTextChars = rules.at("/frontend/hidden/encodedTextChars").intValue();
    encodedTextEntropy = rules.at("/frontend/hidden/encodedTextEntropy").doubleValue();
  }

  void scan(String file, JsTokens tokens, int firstLine, Findings findings) {
    Set<String> scrambled = new HashSet<>();
    for (int i = 0; i < tokens.size(); i++) {
      String place = file + ":" + (firstLine + tokens.line(i) - 1);
      if (tokens.type(i) == Type.NAME) {
        if (scrambled.size() < scrambledNames
            && SCRAMBLED_NAME.matcher(tokens.text(i)).matches()
            && scrambled.add(tokens.text(i))
            && scrambled.size() == scrambledNames) {
          findings.add("TB-FE-007", place, "Names such as " + tokens.text(i) + " are scrambled.");
        }
        if (isScrambledOrder(tokens, i)) {
          findings.add("TB-FE-007", place, "A loop runs the steps in an order read from a list.");
        }
      } else if (tokens.type(i) == Type.TEXT) {
        if (isEscaped(tokens.raw(i))) {
          findings.add("TB-FE-007", place, "A text is written mostly in escapes.");
        } else if (isEncoded(tokens.raw(i))) {
          findings.add(
              "TB-FE-007",
              place,
              "A text of " + tokens.length(i) + " characters looks like encoded data.");
        }
      }
    }
  }

  /** {@code switch (list[i++])}, the way control flow flattening goes through its steps. */
  private static boolean isScrambledOrder(JsTokens tokens, int i) {
    if (!tokens.is(i, Type.NAME, "switch") || !tokens.isSign(i + 1, '(')) {
      return false;
    }
    int at = i + 3;
    return tokens.isSign(at, '[')
        && at + 4 < tokens.size()
        && tokens.type(at + 1) == Type.NAME
        && (tokens.is(at + 2, Type.SIGN, "++")
            || tokens.isSign(at + 2, '+') && tokens.isSign(at + 3, '+'));
  }

  private boolean isEscaped(String raw) {
    if (raw.length() < escapedMinChars || raw.indexOf('\\') < 0) {
      return false;
    }
    int escaped = 0;
    Matcher matcher = ESCAPE.matcher(raw);
    while (matcher.find()) {
      escaped += matcher.end() - matcher.start();
    }
    return escaped >= raw.length() * escapedShare;
  }

  private boolean isEncoded(String raw) {
    if (raw.length() < encodedTextChars || raw.startsWith("data:")) {
      return false;
    }
    int[] counts = new int[128];
    int spaces = 0;
    for (int i = 0; i < raw.length(); i++) {
      char c = raw.charAt(i);
      if (c >= counts.length) {
        return false;
      }
      counts[c]++;
      spaces += c <= ' ' ? 1 : 0;
    }
    if (spaces > raw.length() / 100) {
      return false;
    }
    double entropy = 0;
    for (int count : counts) {
      if (count > 0) {
        double share = (double) count / raw.length();
        entropy -= share * Math.log(share) / Math.log(2);
      }
    }
    return entropy >= encodedTextEntropy;
  }
}
