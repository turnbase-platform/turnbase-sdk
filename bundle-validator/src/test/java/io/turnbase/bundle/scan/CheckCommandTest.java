package io.turnbase.bundle.scan;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.turnbase.bundle.TestBundles;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CheckCommandTest {

  @TempDir Path tmp;

  private final ByteArrayOutputStream printed = new ByteArrayOutputStream();

  private int run(String... args) {
    return CheckCommand.run(args, new PrintStream(printed, true, UTF_8));
  }

  private int check(byte[] bundle) throws IOException {
    return run(Files.write(tmp.resolve("game.zip"), bundle).toString());
  }

  private String text() {
    return printed.toString(UTF_8);
  }

  @Test
  void aGameThatFollowsTheRulesPassesWithZero() throws IOException {
    assertThat(check(TestBundles.declaredChessBundle())).isZero();
    assertThat(text())
        .endsWith("Result: passed. Rules version " + ScanRules.load().version() + ".\n");
  }

  @Test
  void aBrokenRulePrintsNumberFileReasonFixAndLinkAndEndsWithOne() throws IOException {
    assertThat(check(TestBundles.validChessBundle("1.0.0"))).isEqualTo(1);
    assertThat(text())
        .contains("FAIL    TB-MF-001  manifest.json  \"ageRating\" is missing.\n")
        .contains("                   Add \"ageRating\" with 3, 7, 12, 16 or 18. Details: https://")
        .contains("game-guidelines.md#tb-mf-001\n")
        .endsWith("Result: did not pass (4 to fix). Rules version 1.\n");
  }

  @Test
  void aFindingForTheReviewerPassesAndIsCounted() throws IOException {
    assertThat(check(TestBundles.declaredChessBundle("eval('1 + 1');"))).isZero();
    assertThat(text())
        .contains("REVIEW  TB-FE-003  frontend/main.js")
        .endsWith("Result: passed (1 for the reviewer to look at). Rules version 1.\n");
  }

  @Test
  void aBundleThatIsNotValidSaysTheContentRulesWereNotChecked() throws IOException {
    assertThat(check(TestBundles.chessBundleMissingFrontendEntry("1.0.0"))).isEqualTo(1);
    assertThat(text())
        .contains("FAIL    bundle.paths.frontend  ")
        .contains("The content rules were not checked. Fix the bundle first.\n")
        .contains("Result: did not pass (1 to fix).");
  }

  @Test
  void aFileThatIsNoZipIsAFailNotACrash() throws IOException {
    assertThat(check("not a zip".getBytes(UTF_8))).isEqualTo(1);
    assertThat(text()).startsWith("FAIL ");
  }

  @Test
  void aBundleOverTheUploadLimitIsRefusedWithoutReadingIt() throws IOException {
    Path big = tmp.resolve("big.zip");
    try (RandomAccessFile file = new RandomAccessFile(big.toFile(), "rw")) {
      file.setLength(CheckCommand.MAX_BUNDLE_BYTES + 1);
    }
    assertThat(run(big.toString())).isEqualTo(1);
    assertThat(text()).contains("FAIL    bundle.size  ").contains("64 MB");
  }

  @Test
  void wrongUseEndsWithTwoSoABuildCanTellItFromAFail() {
    assertThat(run()).isEqualTo(2);
    assertThat(run("a.zip", "b.zip")).isEqualTo(2);
    assertThat(run(tmp.resolve("missing.zip").toString())).isEqualTo(2);
    assertThat(run(tmp.toString())).isEqualTo(2);
    assertThat(text()).contains("Usage: java -jar turnbase-check.jar <game.zip>");
  }

  @Test
  void namesFromTheBundleCannotControlTheTerminal() throws IOException {
    byte[] bundle =
        ScanFixture.zip(java.util.Map.of("manifest.json", "{\"\\u001b[2J\":1}".getBytes(UTF_8)));
    check(bundle);
    assertThat(text()).doesNotContain("\u001b");
  }

  @Test
  void theGuidelinesCanBePrinted() {
    assertThat(run("--guidelines")).isZero();
    assertThat(text()).isEqualTo(Guidelines.markdown(ScanRules.load()));
  }
}
