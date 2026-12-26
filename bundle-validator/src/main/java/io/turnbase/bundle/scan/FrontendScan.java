package io.turnbase.bundle.scan;

import io.turnbase.bundle.ArchiveEntry;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The rules about the files a browser gets: scripts, pages, styles, drawings and data. */
final class FrontendScan {

  private static final Pattern NAMESPACE =
      Pattern.compile("\\bxmlns(?::[\\w-]{1,40})?\\s{0,9}=\\s{0,9}(?:\"[^\"<>]*\"|'[^'<>]*')");
  private static final Pattern DATA_ADDRESS = Pattern.compile("data:[^)\"'\\s]*");
  private static final Pattern SCRIPT =
      Pattern.compile("<script\\b([^<>]{0,2000})>", Pattern.CASE_INSENSITIVE);
  private static final Pattern HANDLER =
      Pattern.compile("<[a-z][^<>]{0,2000}?\\s(on[a-z]{3,30})\\s{0,9}=", Pattern.CASE_INSENSITIVE);
  private static final Pattern OTHER_TYPE =
      Pattern.compile(
          "\\btype\\s*=\\s*[\"']?(?!module\\b|[\"'\\s]|[a-z]+/(?:javascript|ecmascript))",
          Pattern.CASE_INSENSITIVE);

  private final OutsideAddress addresses;
  private final MinifiedCheck minified;
  private final ScriptScan scripts;
  private final List<String> minerNames;

  FrontendScan(ScanRules rules) {
    addresses = new OutsideAddress(rules);
    minified = new MinifiedCheck(rules);
    scripts = new ScriptScan(rules, addresses, minified);
    minerNames = rules.list("/frontend/minerNames");
  }

  void scan(ArchiveEntry entry, Findings findings) {
    String file = entry.name();
    String type = FileScan.typeOf(file);
    switch (type) {
      case "js", "mjs" -> {
        String source = FileScan.asText(entry.data());
        scripts.scan(file, source, 1, findings);
        if (source != null) {
          miners(file, source, findings);
        }
      }
      case "html", "svg", "css", "json" -> {
        String text = FileScan.asText(entry.data());
        if (text != null) {
          scanText(file, type, text, findings);
          miners(file, text, findings);
        }
      }
      case "wasm" -> findings.add("TB-FE-006", file, "This is WebAssembly.");
      default -> {}
    }
  }

  private void scanText(String file, String type, String text, Findings findings) {
    if (type.equals("css")) {
      String style = withoutComments(text);
      String reason = minified.checkStyle(DATA_ADDRESS.matcher(style).replaceAll(""));
      if (reason != null) {
        findings.add("TB-FE-004", file, reason);
      }
      addresses(file, style, findings);
      return;
    }
    String rest = text;
    if (!type.equals("json")) {
      scanTags(file, text, findings);
      rest = blank(ScriptScan.LOADING_TAG, blank(NAMESPACE, text));
    }
    if (type.equals("html")) {
      rest = scanScripts(file, rest, findings);
    }
    addresses(file, rest, findings);
  }

  private static void scanTags(String file, String text, Findings findings) {
    Matcher tag = ScriptScan.LOADING_TAG.matcher(text);
    Lines lines = new Lines(text);
    while (tag.find()) {
      findings.add(
          "TB-FE-001",
          file + ":" + lines.at(tag.start()),
          "A script or frame is loaded from " + tag.group(1) + ".");
    }
    Matcher handler = HANDLER.matcher(text);
    lines = new Lines(text);
    while (handler.find()) {
      findings.add(
          "TB-FE-003",
          file + ":" + lines.at(handler.start()),
          handler.group(1).toLowerCase(Locale.ROOT) + " runs text as code.");
    }
  }

  /** Checks the scripts written into a page and returns the page without them. */
  private String scanScripts(String file, String text, Findings findings) {
    String lower = text.toLowerCase(Locale.ROOT);
    StringBuilder rest = new StringBuilder();
    Matcher start = SCRIPT.matcher(text);
    Lines lines = new Lines(text);
    int from = 0;
    while (start.find(from)) {
      int end = lower.indexOf("</script", start.end());
      end = end < 0 ? text.length() : end;
      if (!OTHER_TYPE.matcher(start.group(1)).find()) {
        scripts.scan(file, text.substring(start.end(), end), lines.at(start.end()), findings);
        blank(rest.append(text, from, start.end()), text, start.end(), end);
      } else {
        rest.append(text, from, end);
      }
      from = end;
    }
    return rest.append(text, from, text.length()).toString();
  }

  private void addresses(String file, String text, Findings findings) {
    Matcher matcher = addresses.matcher(text);
    Lines lines = new Lines(text);
    while (matcher.find()) {
      if (addresses.isOutside(matcher.group())) {
        findings.add(
            "TB-FE-002",
            file + ":" + lines.at(matcher.start()),
            "The address " + matcher.group() + " is outside the bundle.");
      }
    }
  }

  private void miners(String file, String text, Findings findings) {
    String lower = text.toLowerCase(Locale.ROOT);
    for (String name : minerNames) {
      if (lower.contains(name)) {
        findings.add("TB-FE-008", file, "The file names the coin miner " + name + ".");
      }
    }
  }

  private static String withoutComments(String css) {
    StringBuilder rest = new StringBuilder(css.length());
    int from = 0;
    int start = css.indexOf("/*");
    while (start >= 0) {
      int end = css.indexOf("*/", start + 2);
      end = end < 0 ? css.length() : end + 2;
      blank(rest.append(css, from, start), css, start, end);
      from = end;
      start = css.indexOf("/*", from);
    }
    return rest.append(css, from, css.length()).toString();
  }

  /** Takes every match out and keeps the line breaks, so line numbers stay right. */
  private static String blank(Pattern pattern, String text) {
    StringBuilder rest = new StringBuilder(text.length());
    Matcher matcher = pattern.matcher(text);
    int from = 0;
    while (matcher.find()) {
      blank(rest.append(text, from, matcher.start()), text, matcher.start(), matcher.end());
      from = matcher.end();
    }
    return rest.append(text, from, text.length()).toString();
  }

  private static void blank(StringBuilder rest, String text, int from, int to) {
    for (int i = from; i < to; i++) {
      if (text.charAt(i) == '\n') {
        rest.append('\n');
      }
    }
  }

  /** Line numbers for places that are asked for in order. */
  private static final class Lines {
    private final String text;
    private int at;
    private int line = 1;

    Lines(String text) {
      this.text = text;
    }

    int at(int place) {
      for (; at < place; at++) {
        if (text.charAt(at) == '\n') {
          line++;
        }
      }
      return line;
    }
  }
}
