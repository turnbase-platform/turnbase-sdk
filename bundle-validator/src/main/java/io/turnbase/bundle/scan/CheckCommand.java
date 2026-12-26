package io.turnbase.bundle.scan;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.turnbase.bundle.BundleValidator;
import io.turnbase.bundle.Finding;
import io.turnbase.bundle.Severity;
import io.turnbase.bundle.VersionOrdering;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The upload check as a command: {@code java -jar turnbase-check.jar game.zip}. It runs the code
 * the platform runs, with the same rules, and nothing from the bundle. It ends with 0 when the game
 * passed, 1 when something must be fixed and 2 when it was called the wrong way.
 */
public final class CheckCommand {

  /** The largest bundle a user may upload. */
  static final long MAX_BUNDLE_BYTES = 64L << 20;

  private static final long MAX_UNPACKED_BYTES = 256L << 20;

  /** The platform's range of SDK versions is not known here, so every version is accepted. */
  private static final BundleValidator.Options OPTIONS =
      new BundleValidator.Options(
          MAX_UNPACKED_BYTES,
          MAX_UNPACKED_BYTES,
          100,
          20_000,
          1L << 20,
          true,
          new VersionOrdering.Version(0, 0, 0),
          new VersionOrdering.Version(Integer.MAX_VALUE, 0, 0),
          null);

  private static final int PASSED = 0;
  private static final int DID_NOT_PASS = 1;
  private static final int WRONG_USE = 2;

  private CheckCommand() {}

  /**
   * @param args the bundle's path, or {@code --guidelines} to print the rules
   */
  public static void main(String[] args) {
    // The schema library brings a logger without a target, which would warn on every run.
    System.setProperty("slf4j.internal.verbosity", "ERROR");
    System.exit(run(args, new PrintStream(System.out, true, UTF_8)));
  }

  static int run(String[] args, PrintStream out) {
    ScanRules rules = ScanRules.load();
    if (args.length == 1 && args[0].equals("--guidelines")) {
      out.print(Guidelines.markdown(rules));
      return PASSED;
    }
    Path file = args.length == 1 ? Path.of(args[0]) : null;
    if (file == null || !Files.isRegularFile(file)) {
      out.print("Usage: java -jar turnbase-check.jar <game.zip>\n");
      out.print("       java -jar turnbase-check.jar --guidelines\n");
      if (file != null) {
        out.print("There is no file " + ScanText.printable(file.toString()) + "\n");
      }
      return WRONG_USE;
    }
    try {
      if (Files.size(file) > MAX_BUNDLE_BYTES) {
        print(out, Outcome.FAIL, "bundle.size", "The bundle is larger than 64 MB.");
        return result(out, rules, 1, 0);
      }
      return check(Files.readAllBytes(file), rules, out);
    } catch (IOException e) {
      out.print("The file cannot be read: " + ScanText.printable(String.valueOf(e)) + "\n");
      return WRONG_USE;
    }
  }

  private static int check(byte[] bundle, ScanRules rules, PrintStream out) {
    BundleValidator.Result basic = new BundleValidator().validate(bundle, OPTIONS);
    for (Finding finding : basic.findings()) {
      print(
          out,
          finding.severity() == Severity.ERROR ? Outcome.FAIL : Outcome.INFO,
          finding.code(),
          finding.message());
    }
    BundleValidator.Bundle valid = basic.bundle().orElse(null);
    if (valid == null) {
      out.print("The content rules were not checked. Fix the bundle first.\n");
      return result(out, rules, basic.errors().size(), 0);
    }
    ScanReport report = new ContentScanner().scan(valid);
    ScanText.lines(report, rules).forEach(line -> out.print(line + "\n"));
    return result(out, rules, report.count(Outcome.FAIL), report.count(Outcome.REVIEW));
  }

  private static void print(PrintStream out, Outcome outcome, String code, String message) {
    out.print(ScanText.line(outcome, code, message) + "\n");
  }

  private static int result(PrintStream out, ScanRules rules, long fails, long reviews) {
    String result = fails > 0 ? "did not pass (" + fails + " to fix)" : "passed";
    if (fails == 0 && reviews > 0) {
      result += " (" + reviews + " for the reviewer to look at)";
    }
    out.print("Result: " + result + ". Rules version " + rules.version() + ".\n");
    return fails > 0 ? DID_NOT_PASS : PASSED;
  }
}
