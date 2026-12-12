package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.lab.AgentToolRegistrar;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import ai.mobiuslab.workspace.FileSystemWorkspaceManager;
import ai.mobiuslab.workspace.WorkspaceTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CREATE_CODE_MODULE: safety review, workspace write, tool + catalog registration, permission grant, LAB node. */
class GenomeMutatorCodeModuleTest {

    @TempDir
    Path tmp;

    final List<ActionProposal> reviewed = new CopyOnWriteArrayList<>();
    final List<String> registered = new CopyOnWriteArrayList<>();
    final EvolutionFakes.Modules modules = new EvolutionFakes.Modules();
    boolean deny;

    private GenomeMutator mutator() {
        SafetyGate gate = new SafetyGate() {
            @Override
            public SafetyVerdict review(ActionProposal p) {
                throw new UnsupportedOperationException();
            }

            @Override
            public List<SafetyVerdict> reviewAll(List<ActionProposal> p) {
                throw new UnsupportedOperationException();
            }

            @Override
            public SafetyVerdict require(ActionProposal p) {
                reviewed.add(p);
                if (deny) {
                    throw new MobiusException(ErrorCode.SAFETY_DENIED, "denied");
                }
                return null;
            }
        };
        AgentToolRegistrar reg = (agentId, toolId, description, scriptPath) -> {
            registered.add(agentId + "|" + toolId + "|" + scriptPath);
            return toolId;
        };
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("gate", gate);
        bf.addBean("reg", reg);
        return new GenomeMutator(new EvolutionFakes.Prompts(), modules, EvolutionProperties.defaults(),
                new FileSystemWorkspaceManager(tmp, WorkspaceTestSupport.monitor(), null),
                bf.getBeanProvider(SafetyGate.class), bf.getBeanProvider(AgentToolRegistrar.class));
    }

    @Test
    void createsModuleToolAndLabNode() throws Exception {
        Genome parent = EvolutionFakes.genome("g0", Map.of());
        String src = "import sys, json\nprint(json.dumps({'n': len(sys.argv)}))\n";
        Genome child = mutator().apply(parent, List.of(Edit.createCodeModule("count_args", "counts args", src, "a", null)),
                Actor.SYSTEM);
        assertEquals(1, reviewed.size());
        assertEquals(ActionKind.CODE_MODULE_CREATE, reviewed.getFirst().kind());
        assertEquals(src, reviewed.getFirst().content());
        assertEquals(src, Files.readString(tmp.resolve("agents/agent1/modules/count_args.py")));
        assertEquals(List.of("agent1|agent1.count_args|modules/count_args.py"), registered);
        NodeGene lab = child.nodes().stream().filter(n -> n.kind() == NodeKind.LAB).findFirst().orElseThrow();
        assertEquals("agent1.count_args", lab.config().get("toolId"));
        assertEquals("run", lab.config().get("operation"));
        assertTrue(GenomeMutatorTest.edges(child).containsAll(Set.of("a->" + lab.geneId(), lab.geneId() + "->b")));
        assertTrue(child.permissions().labs().contains("agent1.count_args"));
        assertEquals(1, modules.defs.size());
        assertEquals(Map.of("toolId", "agent1.count_args", "operation", "run"), modules.defs.values().iterator().next().config());
    }

    @Test
    void deniedModuleWritesNothing() {
        deny = true;
        Genome parent = EvolutionFakes.genome("g0", Map.of());
        assertThrows(MobiusException.class, () -> mutator().apply(parent,
                List.of(Edit.createCodeModule("evil_mod", "x", "import os", "a", "run")), Actor.SYSTEM));
        assertFalse(Files.exists(tmp.resolve("agents/agent1/modules/evil_mod.py")));
        assertTrue(registered.isEmpty());
    }

    @Test
    void invalidNameRejected() {
        Genome parent = EvolutionFakes.genome("g0", Map.of());
        assertThrows(MobiusException.class, () -> mutator().apply(parent,
                List.of(Edit.createCodeModule("../x", "x", "print(1)", "a", null)), Actor.SYSTEM));
        assertTrue(reviewed.isEmpty());
    }

    @Test
    void reusingALabModuleGrantsItsToolAgain() throws Exception {
        Genome parent = EvolutionFakes.genome("g0", Map.of());
        GenomeMutator m = mutator();
        m.apply(parent, List.of(Edit.createCodeModule("count_args", "counts args",
                "print(1)\n", "a", null)), Actor.SYSTEM);
        var def = modules.defs.values().iterator().next();

        // a later generation that only reuses the catalogued module must still be allowed to call its tool
        Genome reuse = m.apply(parent, List.of(new Edit(Edit.Op.REUSE_MODULE, null, null, null, null, null, "a", null, null, def.moduleId(), def.version())), Actor.SYSTEM);

        assertTrue(reuse.permissions().labs().contains("agent1.count_args"));
        assertTrue(reuse.nodes().stream().anyMatch(n -> n.kind() == NodeKind.LAB));
    }
}
