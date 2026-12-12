package ai.mobiuslab.visual;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** Security tests for the SVG allowlist sanitizer and conformance of every preset. */
class SvgSanitizerTest {

    private static final String NS = "xmlns=\"http://www.w3.org/2000/svg\"";
    private final SvgSanitizer sanitizer = new SvgSanitizer();

    static java.util.List<String> kinds() {
        return PresetCatalog.KIND_HINTS;
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<svg " + NS + " viewBox=\"0 0 24 24\"><script>alert(1)</script></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\" onload=\"alert(1)\"/>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><rect onClick=\"x()\"/></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><foreignObject><div/></foreignObject></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><image href=\"https://evil/x.png\"/></svg>",
            "<svg " + NS + " xmlns:xlink=\"http://www.w3.org/1999/xlink\" viewBox=\"0 0 24 24\"><use xlink:href=\"https://evil/s.svg#a\"/></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><use href=\"#a\"/></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><a href=\"javascript:alert(1)\"><rect/></a></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><linearGradient id=\"g\" href=\"javascript:alert(1)\"/></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><rect fill=\"url(https://evil/x)\"/></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><rect style=\"fill:url('data:image/png;base64,AA')\"/></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><style>@import 'https://evil/x.css';</style></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><style>rect{background:url(http://evil/x)}</style></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><style>rect{background:u\\72l(x)}</style></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><set attributeName=\"onmouseover\" to=\"alert(1)\"/></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><animate attributeName=\"href\" to=\"javascript:alert(1)\"/></svg>",
            "<?xml version=\"1.0\"?><!DOCTYPE svg [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><svg " + NS + " viewBox=\"0 0 24 24\"><title>&xxe;</title></svg>",
            "<!DOCTYPE svg [<!ENTITY a \"aaaa\"><!ENTITY b \"&a;&a;&a;&a;\">]><svg " + NS + " viewBox=\"0 0 24 24\"><desc>&b;</desc></svg>",
            "<svg " + NS + " viewBox=\"0 0 24 24\"><text>hi</text></svg>",
            "<svg viewBox=\"0 0 24 24\"/>",
            "<html " + NS + "/>",
            "not xml at all"
    })
    void rejectsUnsafeSvg(String svg) {
        assertThatThrownBy(() -> sanitizer.sanitize(svg)).isInstanceOf(SvgSanitizer.SvgRejectedException.class)
                .satisfies(e -> assertThat(((SvgSanitizer.SvgRejectedException) e).reasons()).isNotEmpty());
    }

    @Test
    void rejectsOversizedSvg() {
        String big = "<svg " + NS + " viewBox=\"0 0 24 24\"><desc>" + "a".repeat(SvgSanitizer.MAX_BYTES) + "</desc></svg>";
        assertThatThrownBy(() -> sanitizer.sanitize(big)).isInstanceOf(SvgSanitizer.SvgRejectedException.class);
    }

    @Test
    void acceptsLocalReferencesAndNormalizes() {
        String svg = "<svg " + NS + " viewBox=\"0 0 24 24\"><!-- c --><defs><clipPath id=\"c\"><rect width=\"4\" height=\"4\"/></clipPath></defs>"
                + "<g clip-path=\"url(#c)\"><circle cx=\"2\" cy=\"2\" r=\"1\"><animate attributeName=\"opacity\" values=\"1;0;1\" dur=\"2s\" repeatCount=\"indefinite\"/></circle></g></svg>";
        String out = sanitizer.sanitize(svg);
        assertThat(out).startsWith("<svg xmlns=\"http://www.w3.org/2000/svg\"").doesNotContain("<!--").contains("url(#c)");
        assertThat(sanitizer.sanitize(out)).isEqualTo(out);
    }

    @ParameterizedTest
    @MethodSource("kinds")
    void everyPresetConformsToTheGuide(String kind) {
        PresetCatalog.Preset p = PresetCatalog.loadOne(kind);
        assertThat(p.svg().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(6 * 1024);
        assertThat(p.svg()).contains("currentColor").containsAnyOf("viewBox=\"0 0 24 24\"", "viewBox=\"0 0 48 48\"")
                .contains("prefers-reduced-motion");
        assertThat(p.svg().contains("@keyframes") || p.svg().matches("(?s).*<(animate|animateTransform|animateMotion|set)\\b.*"))
                .isTrue();
        String clean = sanitizer.sanitize(p.svg());
        assertThat(clean).contains("currentColor");
    }
}
