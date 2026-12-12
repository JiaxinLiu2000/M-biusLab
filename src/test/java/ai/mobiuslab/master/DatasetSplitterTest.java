package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Deterministic 60/20/20 dataset split. */
class DatasetSplitterTest {

    private static byte[] dataset(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append("{\"input\":{\"q\":\"question ").append(i).append("\"},\"expected\":\"a").append(i)
                    .append("\",\"category\":\"c").append(i % 2).append("\"}\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void splitIsSixtyTwentyTwenty() {
        List<DesignDoc.Task> tasks = DatasetSplitter.split(dataset(20));
        Map<String, Long> counts = tasks.stream().collect(Collectors.groupingBy(DesignDoc.Task::split, Collectors.counting()));
        assertThat(counts).containsEntry("TRAIN", 12L).containsEntry("VALIDATION", 4L).containsEntry("HELD_OUT", 4L);
        assertThat(tasks.get(0).expected()).containsEntry("value", "a0");
        assertThat(tasks.get(1).category()).isEqualTo("c1");
    }

    @Test
    void sameFileGivesSameSplit() {
        List<String> a = DatasetSplitter.split(dataset(10)).stream().map(DesignDoc.Task::split).toList();
        List<String> b = DatasetSplitter.split(dataset(10)).stream().map(DesignDoc.Task::split).toList();
        assertThat(a).isEqualTo(b);
        assertThat(a.stream().filter("TRAIN"::equals).count()).isEqualTo(6);
    }

    private static byte[] grouped(int groups, int perGroup, String field) {
        StringBuilder sb = new StringBuilder();
        for (int g = 0; g < groups; g++) {
            for (int r = 0; r < perGroup; r++) {
                sb.append("{\"input\":\"x").append(g).append('-').append(r).append("\",\"expected\":1,\"")
                        .append(field).append("\":\"p").append(g).append("\"}\n");
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void groupNeverSpansTwoSplits() {
        for (String field : List.of("group", "participant", "subject")) {
            byte[] data = grouped(15, 4, field);
            List<DesignDoc.Task> tasks = DatasetSplitter.split(data);
            Map<String, java.util.Set<String>> splitsByGroup = new java.util.HashMap<>();
            for (int i = 0; i < tasks.size(); i++) {
                splitsByGroup.computeIfAbsent("p" + (i / 4), k -> new java.util.HashSet<>()).add(tasks.get(i).split());
            }
            assertThat(splitsByGroup.values()).allSatisfy(s -> assertThat(s).hasSize(1));
            assertThat(tasks).extracting(DesignDoc.Task::split).contains("TRAIN", "VALIDATION", "HELD_OUT");
            long train = tasks.stream().filter(t -> "TRAIN".equals(t.split())).count();
            assertThat(train).isBetween(32L, 40L);
            assertThat(DatasetSplitter.split(data).stream().map(DesignDoc.Task::split).toList())
                    .isEqualTo(tasks.stream().map(DesignDoc.Task::split).toList());
        }
    }

    @Test
    void ungroupedOrderUnchanged() {
        // Pinned from the pre-grouping implementation: rank i by sha256(seed + ":" + i).
        byte[] data = dataset(10);
        String seed = ai.mobiuslab.common.Json.sha256Hex(new String(data, StandardCharsets.UTF_8));
        List<Integer> order = new java.util.ArrayList<>(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9));
        order.sort(java.util.Comparator.comparing(i -> ai.mobiuslab.common.Json.sha256Hex(seed + ":" + i)));
        String[] expected = new String[10];
        for (int rank = 0; rank < 10; rank++) {
            expected[order.get(rank)] = rank < 6 ? "TRAIN" : rank < 8 ? "VALIDATION" : "HELD_OUT";
        }
        assertThat(DatasetSplitter.split(data).stream().map(DesignDoc.Task::split).toList()).containsExactly(expected);
    }
}
