package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Imports preset icons (new version only when the file changed) and the seed style guide on startup; idempotent. */
@Component
public class VisualSeedLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(VisualSeedLoader.class);

    private final VisualStore store;
    private final SvgSanitizer sanitizer;
    private final StyleGuideService guide;

    /** Creates the loader. */
    public VisualSeedLoader(VisualStore store, SvgSanitizer sanitizer, StyleGuideService guide) {
        this.store = store;
        this.sanitizer = sanitizer;
        this.guide = guide;
    }

    @Override
    public void run(ApplicationArguments args) {
        log.info("visual seed: {} preset icons imported, style guide seeded={}", importPresets(), guide.seedIfEmpty());
    }

    /** Imports every preset whose sanitized SVG differs from the stored latest version; returns the count. */
    public int importPresets() {
        int imported = 0;
        for (PresetCatalog.Preset p : PresetCatalog.load()) {
            String svg = sanitizer.sanitize(p.svg());
            boolean same = store.latest(p.iconId()).map(i -> i.svg().equals(svg)).orElse(false);
            if (!same) {
                store.addVersion(p.iconId(), p.name(), p.kindHint(), svg, IconAsset.PRESET, Actor.SYSTEM);
                imported++;
            }
        }
        return imported;
    }
}
