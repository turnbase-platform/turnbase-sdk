package io.turnbase.bundle.scan;

import java.util.List;

/** How a finding looks as text. The command and the harness print the same lines. */
public final class ScanText {

  private static final String INDENT = " ".repeat(19);

  private ScanText() {}

  /**
   * @param report a scan report
   * @param rules the rules it was made with
   * @return two lines for each finding: what was found, then what to do about it
   */
  public static List<String> lines(ScanReport report, ScanRules rules) {
    return report.findings().stream()
        .flatMap(
            f ->
                List.of(
                    line(f.outcome(), f.rule(), f.file() + "  " + f.reason()),
                    INDENT + f.fix() + " Details: " + rules.link(f.rule()))
                    .stream())
        .toList();
  }

  static String line(Outcome outcome, String rule, String text) {
    return printable(String.format("%-6s  %s  %s", outcome, rule, text));
  }

  /** Text from a bundle nobody trusts must not send control characters to a terminal. */
  static String printable(String text) {
    StringBuilder clean = new StringBuilder(text.length());
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      clean.append(c >= ' ' && c < 0x7F ? c : '?');
    }
    return clean.toString();
  }
}
