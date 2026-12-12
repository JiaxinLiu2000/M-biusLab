package ai.mobiuslab.uiext;

import java.nio.file.Path;

/** Renders a URL into a PNG so the safety officer can review what the user would see. */
public interface ScreenshotProvider {

    /** Captures {@code url} into {@code png}; never throws for an unavailable browser or server. */
    Result capture(String url, Path png);

    /**
     * Outcome of a capture.
     *
     * @param ok     true when a non-empty PNG was written
     * @param path   the PNG path (null when not ok)
     * @param reason why the screenshot is unavailable (null when ok)
     */
    record Result(boolean ok, Path path, String reason) {

        /** Successful capture. */
        public static Result ok(Path path) {
            return new Result(true, path, null);
        }

        /** Failed capture. */
        public static Result failed(String reason) {
            return new Result(false, null, reason);
        }
    }
}
