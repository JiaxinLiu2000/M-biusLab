package ai.mobiuslab.api;

import ai.mobiuslab.memory.MemoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/** Knowledge-graph view of memory notes for the 3D graph page. */
@RestController
public class MemoryGraphController {

    private final MemoryService memory;

    public MemoryGraphController(MemoryService memory) {
        this.memory = memory;
    }

    /** Graph filtered by optional scope / groupId / ownerAgentId. */
    @GetMapping("/api/memory/graph")
    public MemoryService.GraphView graph(@RequestParam(required = false) String scope,
                                         @RequestParam(required = false) String groupId,
                                         @RequestParam(required = false) String ownerAgentId) {
        Map<String, String> filter = new HashMap<>();
        put(filter, "scope", scope);
        put(filter, "groupId", groupId);
        put(filter, "ownerAgentId", ownerAgentId);
        return memory.graph(filter);
    }

    private static void put(Map<String, String> map, String key, String value) {
        if (value != null && !value.isBlank()) {
            map.put(key, value);
        }
    }
}
