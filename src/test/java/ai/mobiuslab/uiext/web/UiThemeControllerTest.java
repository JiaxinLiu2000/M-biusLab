package ai.mobiuslab.uiext.web;

import ai.mobiuslab.uiext.UiDocument;
import ai.mobiuslab.uiext.UiThemeService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Tests the theme defaults endpoint used by the frontend to separate real overrides from built-in tokens. */
class UiThemeControllerTest {

    @Test
    void defaultsAreVersionZeroBuiltInTheme() {
        UiDocument d = new UiThemeController(null).themeDefaults();
        assertThat(d.version()).isZero();
        assertThat(d.kind()).isEqualTo(UiDocument.THEME);
        assertThat(d.content()).isEqualTo(UiThemeService.defaultTheme());
    }
}
