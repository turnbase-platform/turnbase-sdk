package io.turnbase.bundle.scan;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Finds addresses that lead out of the bundle. */
final class OutsideAddress {

  private static final Pattern ADDRESS =
      Pattern.compile(
          "(?:https?|wss?|ftp)://(?:[a-z0-9\\[][^\\s\"'<>\\\\)]*|$)", Pattern.CASE_INSENSITIVE);

  /** An address that takes the scheme of the page, which only counts at the start of a text. */
  private static final Pattern WITHOUT_SCHEME =
      Pattern.compile(
          "\\s*(//[a-z0-9-]{1,63}(?:\\.[a-z0-9-]{1,63})+(?=[/:?#]|$)[^\\s\"'<>]*)",
          Pattern.CASE_INSENSITIVE);

  private final List<String> harmless;

  OutsideAddress(ScanRules rules) {
    harmless = rules.list("/frontend/harmlessAddresses");
  }

  /** The first address in a text, or {@code null}. */
  @Nullable String in(String text) {
    Matcher bare = WITHOUT_SCHEME.matcher(text);
    if (bare.lookingAt()) {
      return bare.group(1);
    }
    Matcher matcher = matcher(text);
    while (matcher.find()) {
      if (isOutside(matcher.group())) {
        return matcher.group();
      }
    }
    return null;
  }

  Matcher matcher(String text) {
    return ADDRESS.matcher(text);
  }

  boolean isOutside(String address) {
    return harmless.stream().noneMatch(address::startsWith);
  }
}
