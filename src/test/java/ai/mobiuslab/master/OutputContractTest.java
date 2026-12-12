package ai.mobiuslab.master;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Sub-agents must be told the answer fields the referee reads, without leaking non-TRAIN tasks. */
class OutputContractTest {

    private static DesignDoc design(List<DesignDoc.Task> tasks) {
        return new DesignDoc("g", "a", "e", List.of(), null, tasks);
    }

    @Test
    void listsTrainFieldsWithCategoricalValuesOnly() {
        String c = MasterDeployer.outputContract(design(List.of(
                new DesignDoc.Task("t1", "TRAIN", "c", Map.of("sequence", "ACGT"), Map.of("label", "promoter")),
                new DesignDoc.Task("t2", "TRAIN", "c", Map.of("sequence", "GGCC"), Map.of("label", "non_promoter")),
                new DesignDoc.Task("h1", "HELD_OUT", "c", Map.of("sequence", "TTTT"), Map.of("secret_field", "x")))));
        assertThat(c).contains("JSON object").contains("label (one of: non_promoter, promoter)");
        assertThat(c).doesNotContain("secret_field");
    }

    @Test
    void emptyWhenNoTrainExpectations() {
        assertThat(MasterDeployer.outputContract(design(List.of()))).isEmpty();
    }
}
