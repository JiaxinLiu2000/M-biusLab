package ai.mobiuslab.visual;

import java.time.Instant;

/** One version of the icon style guide text. */
public record StyleGuideVersion(int version, String text, String reason, String createdBy, Instant createdAt) {
}
