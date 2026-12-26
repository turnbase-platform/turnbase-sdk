package io.turnbase.bundle.scan;

import io.turnbase.bundle.BundleValidator;
import io.turnbase.bundle.Finding;
import io.turnbase.bundle.Severity;
import io.turnbase.bundle.VersionOrdering.Version;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The upload check: the size, then whether the bundle is valid, then the content rules. {@code
 * turnbase-check.jar}, the test harness and the platform all call this class, so a game gets the
 * same answer from each. The limits are part of the check and not a setting: a caller only says
 * which kind of game it has, and what the bundle cannot say about itself.
 */
public final class BundleCheck {

  /** The finding that says the supported SDK versions were not known. */
  public static final String GDK_RANGE_UNCHECKED = "manifest.gdkApiVersion.unchecked";

  private static final Finding RANGE_NOT_CHECKED =
      Finding.warning(
          GDK_RANGE_UNCHECKED,
          "Only the platform knows which gdkApiVersion it supports. It checks this at upload.");

  private static final long MAX_ENTRY_BYTES = 256L << 20;
  private static final int MAX_COMPRESSION_RATIO = 100;
  private static final int MAX_ENTRIES = 20_000;
  private static final long MAX_INFO_DOC_BYTES = 1L << 20;
  private static final Version LOWEST = new Version(0, 0, 0);
  private static final Version HIGHEST = new Version(Integer.MAX_VALUE, 0, 0);

  private final ScanRules rules = ScanRules.load();
  private final BundleValidator validator = new BundleValidator();
  private final ContentScanner scanner = new ContentScanner();

  /** How large a bundle may be. Every other limit is the same for all games. */
  public enum Limits {
    /** A game that a user uploads. */
    USER_GAME(64L << 20, 256L << 20),
    /** A game that the platform publishes itself. */
    OFFICIAL_GAME(256L << 20, 1L << 30);

    private final long bundleBytes;
    private final long unpackedBytes;

    Limits(long bundleBytes, long unpackedBytes) {
      this.bundleBytes = bundleBytes;
      this.unpackedBytes = unpackedBytes;
    }

    /**
     * @return the largest archive
     */
    public long bundleBytes() {
      return bundleBytes;
    }

    /**
     * @return the largest sum of all unpacked files
     */
    public long unpackedBytes() {
      return unpackedBytes;
    }
  }

  /**
   * What only the platform knows.
   *
   * @param jvmRuntimeAllowed whether this game may declare {@code runtime: "jvm"}
   * @param gdkLow the lowest supported {@code gdkApiVersion}
   * @param gdkHigh the highest supported {@code gdkApiVersion}
   * @param version the version the upload was announced with
   */
  public record Upload(
      boolean jvmRuntimeAllowed, Version gdkLow, Version gdkHigh, String version) {}

  /**
   * What the check found.
   *
   * @param basic whether the bundle is valid, and the bundle itself if it is
   * @param notChecked what could not be checked here and is checked at upload
   * @param content what the content rules found, or empty when the bundle is not valid
   * @param rulesVersion the version of the content rules
   */
  public record Result(
      BundleValidator.Result basic,
      List<Finding> notChecked,
      Optional<ScanReport> content,
      int rulesVersion) {

    /**
     * @return whether this bundle may be uploaded
     */
    public boolean passed() {
      return content.isPresent() && fails() == 0;
    }

    /**
     * @return how many findings must be fixed
     */
    public long fails() {
      return basic.errors().size() + count(Outcome.FAIL);
    }

    /**
     * @return how many findings a reviewer should look at
     */
    public long reviews() {
      return count(Outcome.REVIEW);
    }

    private long count(Outcome outcome) {
      return content.map(report -> report.count(outcome)).orElse(0L);
    }
  }

  /**
   * Checks a bundle, and reads no more of it than the limit allows.
   *
   * @param bundle the archive; the caller closes it
   * @param limits which kind of game it is
   * @param upload what the platform knows, or {@code null} away from the platform
   * @return what was found
   * @throws IOException when the stream cannot be read
   */
  public Result run(InputStream bundle, Limits limits, @Nullable Upload upload) throws IOException {
    return run(bundle.readNBytes(Math.toIntExact(limits.bundleBytes() + 1)), limits, upload);
  }

  /**
   * Checks a bundle that is in memory. A bad bundle is a finding, never an exception.
   *
   * @param bundle the archive
   * @param limits which kind of game it is
   * @param upload what the platform knows, or {@code null} away from the platform
   * @return what was found
   */
  public Result run(byte[] bundle, Limits limits, @Nullable Upload upload) {
    BundleValidator.Result basic =
        bundle.length > limits.bundleBytes()
            ? tooLarge(limits)
            : validator.validate(bundle, options(limits, upload));
    return new Result(
        basic,
        upload == null ? List.of(RANGE_NOT_CHECKED) : List.of(),
        basic.bundle().map(scanner::scan),
        rules.version());
  }

  /**
   * @param result a result of this check
   * @return the result as the lines a developer reads
   */
  public List<String> lines(Result result) {
    List<String> lines = new ArrayList<>();
    result.basic().findings().forEach(finding -> lines.add(line(finding)));
    result.notChecked().forEach(finding -> lines.add(line(finding)));
    result
        .content()
        .ifPresentOrElse(
            report -> lines.addAll(ScanText.lines(report, rules)),
            () -> lines.add("The content rules were not checked. Fix the bundle first."));
    String end = result.passed() ? "passed" : "did not pass (" + result.fails() + " to fix)";
    if (result.passed() && result.reviews() > 0) {
      end += " (" + result.reviews() + " for the reviewer to look at)";
    }
    lines.add("Result: " + end + ". Rules version " + result.rulesVersion() + ".");
    return lines;
  }

  private static String line(Finding finding) {
    Outcome outcome = finding.severity() == Severity.ERROR ? Outcome.FAIL : Outcome.INFO;
    return ScanText.line(outcome, finding.code(), finding.message());
  }

  private static BundleValidator.Result tooLarge(Limits limits) {
    String message = "The bundle is larger than " + (limits.bundleBytes() >> 20) + " MB.";
    return new BundleValidator.Result(
        List.of(Finding.error("bundle.size", message)), Optional.empty());
  }

  private static BundleValidator.Options options(Limits limits, @Nullable Upload upload) {
    return new BundleValidator.Options(
        limits.unpackedBytes(),
        MAX_ENTRY_BYTES,
        MAX_COMPRESSION_RATIO,
        MAX_ENTRIES,
        MAX_INFO_DOC_BYTES,
        upload == null || upload.jvmRuntimeAllowed(),
        upload == null ? LOWEST : upload.gdkLow(),
        upload == null ? HIGHEST : upload.gdkHigh(),
        upload == null ? null : upload.version());
  }
}
