package io.turnbase.bundle.scan;

import io.turnbase.bundle.scan.JsTokens.Type;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Tells minified code from readable code by the two things a minifier does. It joins lines, which
 * is measured over the whole file. It also shortens names, which is measured piece by piece,
 * because one renamed library can sit in an otherwise readable file. Honest code can have many
 * short names in a formula, but not many different ones; the number of different short names is
 * what separates the two.
 */
final class MinifiedCheck {

  /** A string counts as this many characters, so a long text does not look like a long line. */
  private static final int TEXT_CHARS = 2;

  private static final Set<String> SHORT_KEYWORDS = Set.of("as", "do", "if", "in", "is", "of");

  private final int minCodeChars;
  private final int longLineChars;
  private final double maxLongLineShare;
  private final int shortNameChars;
  private final double maxShortNameShare;
  private final int minShortNames;
  private final int windowCodeChars;

  MinifiedCheck(ScanRules rules) {
    minCodeChars = rules.at("/frontend/minified/minCodeChars").intValue();
    longLineChars = rules.at("/frontend/minified/longLineChars").intValue();
    maxLongLineShare = rules.at("/frontend/minified/maxLongLineShare").doubleValue();
    shortNameChars = rules.at("/frontend/minified/shortNameChars").intValue();
    maxShortNameShare = rules.at("/frontend/minified/maxShortNameShare").doubleValue();
    minShortNames = rules.at("/frontend/minified/minShortNames").intValue();
    windowCodeChars = rules.at("/frontend/minified/windowCodeChars").intValue();
  }

  /** What makes the script look minified, or {@code null}. */
  @Nullable String check(JsTokens tokens) {
    String lines = checkLines(tokens);
    if (lines != null) {
      return lines;
    }
    String names = checkNames(tokens, 0);
    return names != null ? names : checkNames(tokens, windowCodeChars / 2);
  }

  /** The same for a stylesheet, which has no names to shorten. */
  @Nullable String checkStyle(String css) {
    long all = 0;
    long inLongLines = 0;
    for (String line : (Iterable<String>) css.lines()::iterator) {
      int length = line.strip().length();
      all += length;
      inLongLines += length > longLineChars ? length : 0;
    }
    return longLines(all, inLongLines);
  }

  private @Nullable String checkLines(JsTokens tokens) {
    long all = 0;
    long inLongLines = 0;
    int from = 0;
    while (from < tokens.size()) {
      int line = tokens.line(from);
      long length = 0;
      int i = from;
      for (; i < tokens.size() && tokens.line(i) == line; i++) {
        length += codeChars(tokens, i);
      }
      all += length;
      inLongLines += length > longLineChars ? length : 0;
      from = i;
    }
    return longLines(all, inLongLines);
  }

  private @Nullable String longLines(long all, long inLongLines) {
    if (all < minCodeChars || inLongLines <= all * maxLongLineShare) {
      return null;
    }
    return "%d %% of the code is on lines with more than %d characters."
        .formatted(100 * inLongLines / all, longLineChars);
  }

  private @Nullable String checkNames(JsTokens tokens, int firstWindow) {
    int from = 0;
    int limit = firstWindow == 0 ? windowCodeChars : firstWindow;
    while (from < tokens.size()) {
      long code = 0;
      int names = 0;
      int shortNames = 0;
      Set<String> different = new HashSet<>();
      int i = from;
      for (; i < tokens.size() && code < limit; i++) {
        code += codeChars(tokens, i);
        if (tokens.type(i) != Type.NAME || tokens.isSign(i - 1, '.')) {
          continue;
        }
        if (tokens.length(i) > shortNameChars) {
          names++;
        } else if (!SHORT_KEYWORDS.contains(tokens.text(i))) {
          names++;
          shortNames++;
          different.add(tokens.text(i));
        }
      }
      if (code >= minCodeChars
          && different.size() >= minShortNames
          && shortNames >= names * maxShortNameShare) {
        return String.format(
            Locale.ROOT,
            "From line %d on, %d %% of the names have at most %d characters.",
            tokens.line(from),
            100L * shortNames / names,
            shortNameChars);
      }
      from = i;
      limit = windowCodeChars;
    }
    return null;
  }

  private static int codeChars(JsTokens tokens, int index) {
    Type type = tokens.type(index);
    return type == Type.TEXT || type == Type.PATTERN ? TEXT_CHARS : tokens.length(index);
  }
}
