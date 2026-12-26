package io.turnbase.bundle.scan;

import static io.turnbase.bundle.scan.BundleCheck.Limits.OFFICIAL_GAME;
import static io.turnbase.bundle.scan.BundleCheck.Limits.USER_GAME;
import static org.assertj.core.api.Assertions.assertThat;

import io.turnbase.bundle.CheckedBundles;
import io.turnbase.bundle.CheckedBundles.Checked;
import io.turnbase.bundle.Finding;
import io.turnbase.bundle.TestBundles;
import io.turnbase.bundle.VersionOrdering.Version;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class BundleCheckTest {

  private static final int RULES = ScanRules.load().version();

  private final BundleCheck check = new BundleCheck();

  static List<Checked> bundles() {
    return CheckedBundles.all();
  }

  @ParameterizedTest
  @MethodSource("bundles")
  void theSharedBundlesGetTheirKnownResult(Checked expected) {
    for (BundleCheck.Limits limits : BundleCheck.Limits.values()) {
      BundleCheck.Result result = check.run(expected.bundle(), limits, null);
      assertThat(result.passed()).isEqualTo(expected.passed());
      assertThat(codes(result)).isEqualTo(expected.codes());
      assertThat(result.rulesVersion()).isEqualTo(RULES);
    }
  }

  @Test
  void theContentRulesRunOnlyOnABundleThatIsValid() {
    BundleCheck.Result broken = user(TestBundles.chessBundleMissingFrontendEntry("1.0.0"));
    assertThat(broken.content()).isEmpty();
    assertThat(broken.fails()).isEqualTo(1);

    BundleCheck.Result undeclared = user(TestBundles.validChessBundle("1.0.0"));
    assertThat(undeclared.basic().valid()).isTrue();
    assertThat(undeclared.fails()).isEqualTo(4);
    assertThat(undeclared.passed()).isFalse();
  }

  @Test
  void aUsersGameIsLimitedMoreThanAnOfficialOne() {
    assertThat(USER_GAME.bundleBytes()).isEqualTo(64L << 20);
    assertThat(USER_GAME.unpackedBytes()).isEqualTo(256L << 20);
    assertThat(OFFICIAL_GAME.bundleBytes()).isEqualTo(256L << 20);
    assertThat(OFFICIAL_GAME.unpackedBytes()).isEqualTo(1L << 30);
  }

  @ParameterizedTest
  @EnumSource(BundleCheck.Limits.class)
  void aBundleOverTheLimitIsRefusedAndNotReadToItsEnd(BundleCheck.Limits limits)
      throws IOException {
    CountingZeros endless = new CountingZeros();
    BundleCheck.Result result = check.run(endless, limits, null);
    assertThat(codes(result)).containsExactly("bundle.size");
    assertThat(result.passed()).isFalse();
    assertThat(result.basic().errors().getFirst().message())
        .isEqualTo("The bundle is larger than " + (limits.bundleBytes() >> 20) + " MB.");
    assertThat(endless.read).isEqualTo(limits.bundleBytes() + 1);
  }

  @Test
  void aStreamGivesTheResultOfItsBytes() throws IOException {
    byte[] bundle = TestBundles.validChessBundle("1.0.0");
    assertThat(codes(check.run(new ByteArrayInputStream(bundle), USER_GAME, null)))
        .isNotEmpty()
        .isEqualTo(codes(user(bundle)));
  }

  @Test
  void whatOnlyThePlatformKnowsIsCheckedWhenItIsGiven() {
    Version v03 = new Version(0, 3, 0);
    byte[] bundle = TestBundles.declaredChessBundle();
    assertThat(codes(platform(bundle, true, v03, "1.0.0"))).isEmpty();
    assertThat(platform(bundle, true, v03, "1.0.0").notChecked()).isEmpty();
    assertThat(codes(platform(bundle, true, v03, "2.0.0"))).containsExactly("manifest.version");
    assertThat(codes(platform(bundle, false, v03, "1.0.0")))
        .containsExactly("bundle.runtime.trust");
    assertThat(codes(platform(bundle, true, new Version(0, 2, 0), "1.0.0"))).hasSize(1);
  }

  @Test
  void withoutThePlatformTheResultSaysWhatWasNotChecked() {
    BundleCheck.Result result = user(TestBundles.declaredChessBundle());
    assertThat(result.notChecked())
        .extracting(Finding::code)
        .containsExactly(BundleCheck.GDK_RANGE_UNCHECKED);
    assertThat(check.lines(result))
        .anyMatch(line -> line.startsWith("INFO    " + BundleCheck.GDK_RANGE_UNCHECKED));
  }

  private BundleCheck.Result user(byte[] bundle) {
    return check.run(bundle, USER_GAME, null);
  }

  private BundleCheck.Result platform(byte[] bundle, boolean jvm, Version gdkHigh, String version) {
    return check.run(
        bundle, OFFICIAL_GAME, new BundleCheck.Upload(jvm, new Version(0, 1, 0), gdkHigh, version));
  }

  private static List<String> codes(BundleCheck.Result result) {
    return Stream.concat(
            result.basic().findings().stream().map(Finding::code),
            result.content().stream().flatMap(r -> r.findings().stream()).map(ScanFinding::rule))
        .distinct()
        .sorted()
        .toList();
  }

  /** A file of zeros without an end, which counts what is taken from it. */
  private static final class CountingZeros extends InputStream {
    long read;

    @Override
    public int read() {
      read++;
      return 0;
    }

    @Override
    public int read(byte[] target, int offset, int length) {
      read += length;
      return length;
    }
  }
}
