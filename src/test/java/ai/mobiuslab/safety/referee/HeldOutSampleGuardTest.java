package ai.mobiuslab.safety.referee;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.driver.MockInstruments;
import ai.mobiuslab.device.driver.MockLabWorld;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.safety.SafetyTestSupport.StubGateway;
import ai.mobiuslab.wiring.HeldOutSampleGuard;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The mock sequencer serves TRAIN samples but refuses samples that are HELD_OUT task inputs. */
class HeldOutSampleGuardTest {

    private static final String TRAIN_SEQ = "ACGTACGTACGTACGTACGTACGTACGTACGTACGTACGT";
    private static final String HELD_SEQ = "TTTTGGGGCCCCAAAATTTTGGGGCCCCAAAATTTTGGGG";

    private final MonitorBus monitor = mock(MonitorBus.class);
    private MockLabWorld world;

    @BeforeEach
    void setUp() {
        DefaultRefereeService referee = new DefaultRefereeService(new DefaultRefereeServiceTest.MemStore(),
                new StubGateway(), monitor, RefereeProperties.defaults(), new ai.mobiuslab.llm.ModelRegistry());
        world = new MockLabWorld(Map.of("p001", TRAIN_SEQ, "p002", HELD_SEQ));
        world.setSampleGuard(new HeldOutSampleGuard(referee, monitor));
        CriteriaSpec spec = new CriteriaSpec("g1", "promoters", List.of(
                new Criterion("exact", null, Criterion.Kind.EXACT, Map.of(), 1)), 0.02);
        referee.lock("g1", spec, List.of(
                new TaskCase("t1", Split.TRAIN, "c", Map.of("sequence", TRAIN_SEQ), Map.of("label", "a")),
                new TaskCase("t2", Split.HELD_OUT, "c", Map.of("sequence", HELD_SEQ.toLowerCase()), Map.of("label", "b"))),
                Actor.USER);
    }

    private Map<String, Object> reads(String sampleId) {
        Map<String, Object> out = new LinkedHashMap<>();
        MockInstruments.execute(world, "sequencer", "get_reads", Map.of("sample_id", sampleId, "n", 2), out);
        return out;
    }

    @Test
    void trainSampleIsServed() {
        assertThat(reads("p001")).containsEntry("consensus", TRAIN_SEQ);
        verify(monitor, never()).emit(argThat(e -> e.type() == EventType.SAFETY_VERDICT));
    }

    @Test
    void heldOutSampleIsRefusedWithEvent() {
        assertThatThrownBy(() -> reads("p002")).isInstanceOf(MobiusException.class)
                .satisfies(e -> assertThat(((MobiusException) e).code()).isEqualTo(ErrorCode.FORBIDDEN));
        Map<String, Object> qpcr = new LinkedHashMap<>();
        assertThatThrownBy(() -> MockInstruments.execute(world, "qpcr", "amplify",
                Map.of("sample_id", "p002", "cycles", 40), qpcr)).isInstanceOf(MobiusException.class);
        verify(monitor, org.mockito.Mockito.times(2)).emit(argThat(e -> e.type() == EventType.SAFETY_VERDICT));
    }
}
