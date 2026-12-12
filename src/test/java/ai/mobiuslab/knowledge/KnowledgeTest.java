package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Seed loading, link integrity, skill retrieval and safety-gated skill proposals. */
class KnowledgeTest {

    private final KnowledgeFakes.Memory memory = new KnowledgeFakes.Memory();
    private final KnowledgeFakes.Store store = new KnowledgeFakes.Store();
    private final SafetyGate gate = mock(SafetyGate.class);

    @SuppressWarnings("unchecked")
    private DefaultSkillLibrary library() {
        ObjectProvider<SafetyGate> p = mock(ObjectProvider.class);
        when(p.getObject()).thenReturn(gate);
        return new DefaultSkillLibrary(store, memory, memory, p, new ai.mobiuslab.memory.HashingEmbedder());
    }

    @Test
    void seedsOnceAndSecondRunInsertsNothing() {
        SeedKnowledgeLoader loader = new SeedKnowledgeLoader(store, memory);
        SeedKnowledgeLoader.SeedStatus first = loader.load();
        assertTrue(first.files() >= 20, "files=" + first.files());
        assertEquals(first.files(), first.inserted());
        assertEquals(first.files(), memory.notes.size());
        assertTrue(memory.notes.values().stream().allMatch(n -> n.scope().name().equals("PUBLIC")));
        assertTrue(memory.notes.values().stream().anyMatch(n -> n.kind().equals("PLATFORM_DOC")));
        SeedKnowledgeLoader.SeedStatus second = loader.load();
        assertEquals(0, second.inserted());
        assertEquals(first.files(), second.unchanged());
        assertEquals(first.files(), memory.notes.size());
    }

    @Test
    void seedFilesHaveNoDanglingLinksAndLinksBecomeNoteLinks() {
        SeedKnowledgeLoader loader = new SeedKnowledgeLoader(store, memory);
        List<SeedDoc> docs = loader.docs();
        Set<String> ids = docs.stream().map(SeedDoc::seedId).collect(Collectors.toSet());
        for (SeedDoc d : docs) {
            for (String l : d.links()) {
                assertTrue(ids.contains(l), d.path() + " links unknown [[" + l + "]]");
            }
            if (d.kind().equals("SKILL")) {
                assertTrue(d.field("summary") != null && d.field("whenToUse") != null, d.path());
            }
        }
        SeedKnowledgeLoader.SeedStatus s = loader.load();
        assertTrue(s.danglingLinks().isEmpty(), s.danglingLinks().toString());
        MemoryNote index = memory.notes.values().stream().filter(n -> n.tags().contains("platform.index")).findFirst()
                .orElseThrow();
        assertTrue(index.links().size() >= 10);
        assertTrue(index.links().stream().allMatch(memory.notes::containsKey));
        assertFalse(index.body().contains("[["));
    }

    @Test
    void changedSeedSupersedesPreviousNote(@TempDir Path dir) throws Exception {
        Path k = Files.createDirectories(dir.resolve("knowledge"));
        Files.writeString(k.resolve("a.md"), skill("v1 body links [[platform.b]]"));
        Files.writeString(k.resolve("b.md"), "---\nid: platform.b\ntitle: B\nkind: PLATFORM_DOC\ntags: [x]\n---\nB body\n");
        SeedKnowledgeLoader loader = new SeedKnowledgeLoader(store, memory, dir.toUri() + "knowledge/*.md");
        assertEquals(2, loader.load().inserted());
        String oldNote = store.seed("skill.a").orElseThrow().noteId();

        Files.writeString(k.resolve("a.md"), skill("v2 body links [[platform.b]]"));
        SeedKnowledgeLoader.SeedStatus s = loader.load();
        assertEquals(1, s.inserted());
        assertEquals(1, s.superseded());
        String newNote = store.seed("skill.a").orElseThrow().noteId();
        MemoryNote old = memory.notes.get(oldNote);
        assertTrue(old.invalidated());
        assertEquals(newNote, old.supersededBy());
        assertTrue(memory.notes.get(oldNote).body().contains("v1"), "old note never overwritten");
        Skill latest = store.latest("skill.a").orElseThrow();
        assertEquals(2, latest.version());
        assertEquals(newNote, latest.noteId());
        assertEquals(List.of(store.seed("platform.b").orElseThrow().noteId()), memory.notes.get(newNote).links());
    }

    @Test
    void findReturnsExperimentDesignSkill() {
        new SeedKnowledgeLoader(store, memory).load();
        List<Skill> found = library().find("agt_x", "design a controlled experiment with baselines", 3);
        assertTrue(found.stream().anyMatch(s -> s.skillId().equals("skill.experiment-design")),
                found.stream().map(Skill::skillId).toList().toString());
        assertEquals("seed", found.getFirst().origin());
    }

    @Test
    void proposeRequiresSafetyAndSupersedes() {
        new SeedKnowledgeLoader(store, memory).load();
        DefaultSkillLibrary lib = library();
        Skill before = lib.get("skill.experiment-design");
        Skill next = lib.propose(Actor.agent("agt_1"), "agt_1", new SkillDraft("skill.experiment-design",
                "Experiment design", "Use held-in validation splits.", "Before comparisons.", "1. Define controls."), "learned");
        ArgumentCaptor<ActionProposal> cap = ArgumentCaptor.forClass(ActionProposal.class);
        verify(gate).require(cap.capture());
        assertEquals(ActionKind.MEMORY_SHARED_WRITE, cap.getValue().kind());
        assertEquals("skill.experiment-design", cap.getValue().target());
        assertEquals(before.version() + 1, next.version());
        assertEquals("agent", next.origin());
        assertEquals(next.version(), lib.get("skill.experiment-design").version());
        assertTrue(memory.notes.get(before.noteId()).invalidated());
        assertEquals(next.noteId(), memory.notes.get(before.noteId()).supersededBy());
        lib.recordUse("skill.experiment-design", "agt_1", true);
        assertEquals(1, lib.get("skill.experiment-design").uses());

        int notes = memory.notes.size();
        when(gate.require(any())).thenThrow(new IllegalStateException("denied"));
        assertThrows(IllegalStateException.class, () -> lib.propose(Actor.agent("agt_1"), "agt_1",
                new SkillDraft(null, "Bad", "s", "w", "b"), "r"));
        assertEquals(notes, memory.notes.size());
        assertTrue(store.latest("skill.agent.bad").isEmpty());
    }

    private static String skill(String body) {
        return "---\nid: skill.a\ntitle: \"Skill A\"\nkind: SKILL\ntags: [t]\nskillId: skill.a\nname: \"Skill A\"\n"
                + "summary: \"Does A.\"\nwhenToUse: \"When A.\"\n---\n" + body + "\n";
    }
}
