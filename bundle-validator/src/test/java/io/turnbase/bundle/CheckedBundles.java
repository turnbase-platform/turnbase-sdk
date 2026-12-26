package io.turnbase.bundle;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.List;

/**
 * Bundles with a known result. They are published with the tests of this module, so everything that
 * runs the upload check can prove that it gives the same answers.
 */
public final class CheckedBundles {

  private CheckedBundles() {}

  /**
   * One bundle and what the check must say about it.
   *
   * @param name what the bundle shows
   * @param bundle the archive
   * @param passed whether it may be uploaded
   * @param codes every code that is found, sorted, each once
   */
  public record Checked(String name, byte[] bundle, boolean passed, List<String> codes) {

    @Override
    public String toString() {
      return name;
    }
  }

  /**
   * @return all of them; the result holds for a user's game and for an official one
   */
  public static List<Checked> all() {
    return List.of(
        new Checked("follows the rules", TestBundles.declaredChessBundle(), true, List.of()),
        new Checked(
            "something for the reviewer",
            TestBundles.declaredChessBundle("eval('1 + 1');"),
            true,
            List.of("TB-FE-003")),
        new Checked(
            "no declarations",
            TestBundles.validChessBundle("1.0.0"),
            false,
            List.of("TB-MF-001", "TB-MF-002", "TB-MF-003", "TB-MF-004")),
        new Checked(
            "no frontend file",
            TestBundles.chessBundleMissingFrontendEntry("1.0.0"),
            false,
            List.of("bundle.paths.frontend")),
        new Checked(
            "no zip", "not a zip".getBytes(UTF_8), false, List.of("bundle.archive.format")));
  }
}
