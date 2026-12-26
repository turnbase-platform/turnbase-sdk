package io.turnbase.bundle.scan;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The upload check as a command: {@code java -jar turnbase-check.jar game.zip}. It runs {@link
 * BundleCheck}, as the platform does, and nothing from the bundle. It ends with 0 when the game
 * passed, 1 when something must be fixed and 2 when it was called the wrong way.
 */
public final class CheckCommand {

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
    if (args.length == 1 && args[0].equals("--guidelines")) {
      out.print(Guidelines.markdown(ScanRules.load()));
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
    try (InputStream bundle = Files.newInputStream(file)) {
      BundleCheck check = new BundleCheck();
      BundleCheck.Result result = check.run(bundle, BundleCheck.Limits.USER_GAME, null);
      check.lines(result).forEach(line -> out.print(line + "\n"));
      return result.passed() ? PASSED : DID_NOT_PASS;
    } catch (IOException e) {
      out.print("The file cannot be read: " + ScanText.printable(String.valueOf(e)) + "\n");
      return WRONG_USE;
    }
  }
}
