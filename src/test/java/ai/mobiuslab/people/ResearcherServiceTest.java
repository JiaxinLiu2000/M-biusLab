package ai.mobiuslab.people;

import static org.assertj.core.api.Assertions.assertThat;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.monitor.MasterTestSpans;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Researcher identity resolution, speaker context and PERSON memory notes. */
class ResearcherServiceTest {

    private final InMemoryResearcherStore store = new InMemoryResearcherStore();
    private final InMemoryMemory memory = new InMemoryMemory();
    private final ResearcherService service = new ResearcherService(store, memory, new MasterTestSpans());
    private final ResearcherContext context = new ResearcherContext(service);

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private void request(String header, String param) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        if (header != null) {
            req.addHeader(ResearcherContext.HEADER, header);
        }
        if (param != null) {
            req.setParameter(ResearcherContext.PARAM, param);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    @Test
    void headerIdentifiesTheResearcher() {
        service.save("alice", "Alice Chen", "PI", "Leads the promoter project", Map.of(), Actor.USER);
        request("alice", null);
        assertThat(context.current().displayName()).isEqualTo("Alice Chen");
        assertThat(store.find("alice").orElseThrow().lastSeenAt()).isNotNull();
    }

    @Test
    void missingOrInvalidHeaderFallsBackToDefault() {
        request(null, null);
        assertThat(context.current().id()).isEqualTo(Researcher.DEFAULT_ID);
        request("bad id with spaces", null);
        assertThat(ResearcherContext.currentId()).isEqualTo(Researcher.DEFAULT_ID);
        RequestContextHolder.resetRequestAttributes();
        assertThat(ResearcherContext.currentId()).isEqualTo(Researcher.DEFAULT_ID);
    }

    @Test
    void queryParameterIdentifiesEventSourceClients() {
        request(null, "bob");
        assertThat(context.current().id()).isEqualTo("bob");
        assertThat(store.find("bob")).isPresent();
    }

    @Test
    void personNoteUpsertSupersedesThePreviousNote() {
        service.save("alice", "Alice Chen", "PI", null, Map.of(), Actor.USER);
        MemoryNote first = service.remember("master-p1", "alice", "p1", "Compare promoter classifiers on GC content");
        MemoryNote second = service.remember("master-p1", "alice", "p1", "Show promoter accuracy per chromosome");

        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(second.kind()).isEqualTo(ResearcherService.PERSON);
        assertThat(second.scope()).isEqualTo(MemoryScope.PUBLIC);
        assertThat(second.body()).contains("Compare promoter classifiers").contains("Show promoter accuracy")
                .contains("Interests: promoter");
        MemoryNote old = memory.notes.get(first.id());
        assertThat(old.invalidated()).isTrue();
        assertThat(old.supersededBy()).isEqualTo(second.id());
        assertThat(store.personNote("alice", "master-p1")).contains(second.id());
        assertThat(service.speaker("alice", "master-p1")).contains("Alice Chen").contains("PI")
                .contains("Show promoter accuracy");
    }
}
