package ai.mobiuslab.visual;

/** One immutable version of an icon (sanitized SVG text); origin is "preset" or "agent". */
public record IconAsset(String iconId, int version, String name, String kindHint, String svg, String origin) {

    /** Origin of icons shipped in {@code visual/presets}. */
    public static final String PRESET = "preset";
    /** Origin of icons drawn by agents via {@link IconGenerator}. */
    public static final String AGENT = "agent";
}
