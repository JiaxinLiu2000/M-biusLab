package ai.mobiuslab.wiring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.runtime.RunningGenomes;
import ai.mobiuslab.topology.TriggerScheduler;
import java.util.Set;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** A lab tool only the running candidate genome lists is allowed for that run and denied again afterwards. */
class CandidateLabPermissionTest {

    @Test
    void candidateGenomeLabsAreAllowedWhileItRuns() throws Exception {
        GenomeService genomes = mock(GenomeService.class);
        Genome active = mock(Genome.class);
        when(active.id()).thenReturn("gen-active");
        when(active.permissions()).thenReturn(null);
        when(genomes.active("agt-1")).thenReturn(active);

        RunningGenomes running = new RunningGenomes();
        BiPredicate<String, String> permission = new GenomeDrivenPolicies(genomes, mock(TriggerScheduler.class),
                new StaticListableBeanFactory().getBeanProvider(ai.mobiuslab.device.DeviceService.class), running)
                .labPermission();

        assertThat(permission.test("agt-1", "agt-1.kmer_scorer")).isFalse();
        try (AutoCloseable ignored = running.open("agt-1", Set.of("agt-1.kmer_scorer"))) {
            assertThat(permission.test("agt-1", "agt-1.kmer_scorer")).isTrue();
            assertThat(permission.test("agt-2", "agt-1.kmer_scorer")).isFalse();
        }
        assertThat(permission.test("agt-1", "agt-1.kmer_scorer")).isFalse();
    }

    @Test
    void parallelRunsOfTheSameCandidateShareOneGrant() throws Exception {
        RunningGenomes running = new RunningGenomes();
        AutoCloseable first = running.open("agt-1", Set.of("t"));
        AutoCloseable second = running.open("agt-1", Set.of("t"));
        first.close();
        assertThat(running.permits("agt-1", "t")).isTrue();
        second.close();
        assertThat(running.permits("agt-1", "t")).isFalse();
    }
}
