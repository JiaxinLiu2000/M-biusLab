package ai.mobiuslab.visual;

import static org.assertj.core.api.Assertions.assertThat;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.genome.ModuleDef;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.monitor.MasterTestSpans;
import ai.mobiuslab.visual.web.VisualController;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Node/module icon bindings through the REST controller and the module icon binder's no-LLM path. */
class IconBindingEndpointTest {

    private static final String SVG = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\">"
            + "<circle cx=\"12\" cy=\"12\" r=\"6\" fill=\"none\" stroke=\"currentColor\"/></svg>";

    private final InMemoryVisualStore store = new InMemoryVisualStore();
    private final DefaultIconService icons = new DefaultIconService(store, new MasterTestSpans());
    private final VisualController controller = new VisualController(icons, null, null);

    @Test
    void nodeBindingWithSlashIdIsListedByEntityType() {
        store.addVersion("agent-lab", "Lab", "lab", SVG, IconAsset.AGENT, Actor.SYSTEM);
        IconAsset bound = controller.bindEntity(new VisualController.EntityBindRequest("node", "agt-1/llm-1", "agent-lab"));
        assertThat(bound.iconId()).isEqualTo("agent-lab");
        controller.bindEntity(new VisualController.EntityBindRequest("module", "code-agt-1-gel", "agent-lab"));

        assertThat(controller.bindings("node")).containsExactly(new IconBinding("node", "agt-1/llm-1", "agent-lab"));
        assertThat(controller.bindings(null)).hasSize(2);
        assertThat(icons.iconFor("node", "agt-1/llm-1", "llm").iconId()).isEqualTo("agent-lab");
    }

    @Test
    void moduleBinderSkipsSilentlyWithoutGenerator() {
        StaticListableBeanFactory bf = new StaticListableBeanFactory(Map.of("icons", icons));
        ModuleIconBinder binder = new ModuleIconBinder(bf.getBeanProvider(IconGenerator.class),
                bf.getBeanProvider(IconService.class), Runnable::run);
        binder.onRegistered(new ModuleDef("code-agt-1-gel", 1, NodeKind.LAB, "gel", "reads gels", Map.of(), null, 0, 0),
                Actor.agent("agt-1"));
        assertThat(controller.bindings(ModuleIconBinder.MODULE)).isEmpty();
    }
}
