package io.turnbase.harness;

import io.turnbase.bundle.BundleValidator;
import io.turnbase.bundle.Finding;
import io.turnbase.bundle.Severity;
import io.turnbase.bundle.scan.BundleCheck;
import io.turnbase.bundle.scan.ScanReport;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Runs the shared bundle validator against a game project before launch ({@code test-harness.md}
 * §6, FR-HARNESS-002). A project directory is an unpacked bundle: {@code manifest.json} at its root
 * plus every path the manifest declares. The directory is zipped in memory and handed to the same
 * {@link BundleCheck} the upload pipeline uses, so the two cannot disagree about what a bundle is.
 */
public final class PreLaunchCheck {

  /** The finding code for the check the harness structurally cannot perform. */
  public static final String GDK_RANGE_UNCHECKED = BundleCheck.GDK_RANGE_UNCHECKED;

  private PreLaunchCheck() {}

  /**
   * The result of the pre-launch check.
   *
   * @param findings every finding, plus the harness's own {@link #GDK_RANGE_UNCHECKED} warning
   * @param validation the validator's result, for the launcher to read the manifest from
   * @param content what the content rules found, or empty when the bundle is not valid
   * @param launch whether the launch may proceed
   */
  public record Outcome(
      List<Finding> findings,
      BundleValidator.Result validation,
      Optional<ScanReport> content,
      boolean launch) {}

  /**
   * Checks the project. The content rules decide what may be uploaded, not what may be tried out,
   * so they are reported and never stop a launch.
   *
   * @param projectDir the game project directory
   * @param config the harness configuration
   * @return the outcome; {@code launch} is false for any fatal finding, and for any warning when
   *     {@link HarnessConfig#failOnWarnings()}
   */
  public static Outcome run(Path projectDir, HarnessConfig config) {
    // The larger limits: a game may be tried out before it is small enough to upload.
    BundleCheck.Result check =
        new BundleCheck().run(zip(projectDir), BundleCheck.Limits.OFFICIAL_GAME, null);
    BundleValidator.Result result = check.basic();
    List<Finding> findings = new ArrayList<>(result.findings());
    findings.addAll(check.notChecked());
    boolean fatal = findings.stream().anyMatch(f -> f.severity() == Severity.ERROR);
    // The range warning is unconditional, so it must not trip failOnWarnings by itself.
    boolean warned = result.findings().stream().anyMatch(f -> f.severity() == Severity.WARNING);
    return new Outcome(
        List.copyOf(findings),
        result,
        check.content(),
        !fatal && !(config.failOnWarnings() && warned));
  }

  /** Zips a project directory in memory, leaving out {@code harness.json}. */
  static byte[] zip(Path projectDir) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(out);
        Stream<Path> files = Files.walk(projectDir)) {
      for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
        String name = projectDir.relativize(file).toString().replace('\\', '/');
        if (name.equals(HarnessConfig.FILE_NAME)) {
          continue;
        }
        zip.putNextEntry(new ZipEntry(name));
        zip.write(Files.readAllBytes(file));
        zip.closeEntry();
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return out.toByteArray();
  }
}
