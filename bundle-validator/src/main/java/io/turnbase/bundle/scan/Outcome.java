package io.turnbase.bundle.scan;

/** What a finding of the content scan means for the game. */
public enum Outcome {
  /** The bundle is refused until this is fixed. */
  FAIL,
  /** The bundle is accepted, and a person looks at this before the game is listed. */
  REVIEW,
  /** Advice only. */
  INFO
}
