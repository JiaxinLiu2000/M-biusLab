package ai.mobiuslab.api;

import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.agent.AgentRepository;
import ai.mobiuslab.device.DeviceInfo;
import ai.mobiuslab.device.DeviceRegistry;
import ai.mobiuslab.genome.Access;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.GenomeTemplates;
import ai.mobiuslab.genome.PermissionSet;
import ai.mobiuslab.lab.LabRegistry;
import ai.mobiuslab.lab.LabTool;
import ai.mobiuslab.master.MasterStore;
import ai.mobiuslab.master.Project;
import ai.mobiuslab.master.ProjectPhase;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.MonitorStats;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.topology.ActivationPolicy;
import ai.mobiuslab.topology.AgentMessage;
import ai.mobiuslab.topology.AgentMessageStore;
import ai.mobiuslab.topology.TeamEdge;
import ai.mobiuslab.topology.TeamTopology;
import ai.mobiuslab.topology.TopologyService;
import ai.mobiuslab.visual.IconAsset;
import ai.mobiuslab.visual.IconService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /api/agents/{id} and /api/canvas/{projectId} aggregation over fakes. */
class AgentCanvasControllerTest {

    final AgentRepository agents = mock(AgentRepository.class);
    final GenomeService genomes = mock(GenomeService.class);
    final MonitorBus bus = mock(MonitorBus.class);
    final MasterStore store = mock(MasterStore.class);
    final TopologyService topology = mock(TopologyService.class);
    final LabRegistry labs = mock(LabRegistry.class);
    final AgentMessageStore messages = mock(AgentMessageStore.class);
    final DeviceRegistry devices = mock(DeviceRegistry.class);
    final IconService icons = mock(IconService.class);
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        Instant now = Instant.now();
        AgentRecord master = new AgentRecord("master-p1", "master", "MASTER", null, "g0", "ACTIVE", "master", now);
        AgentRecord sub = new AgentRecord("agt_s", "solver", "SUB", "master-p1", "g1", "ACTIVE", "solver", now);
        when(agents.find("agt_s")).thenReturn(Optional.of(sub));
        when(agents.list()).thenReturn(List.of(master, sub, new AgentRecord("x", "other", "SUB", "master-p2", null, "ACTIVE", "o", now)));
        Genome base = GenomeTemplates.singleLlmAgent("agt_s", "solver", "solves", "agent.generic.task", "m");
        Genome g = new Genome("g1", "agt_s", "lin", null, 0, "solver", "solves", base.models(), base.nodes(), base.edges(),
                null, new PermissionSet(Map.of("PUBLIC", Access.READ, "GROUP:p1", Access.READ_WRITE), Set.of("project-read"),
                Set.of("python-runner"), Access.READ, false), null, null, Map.of(), null);
        when(genomes.active("agt_s")).thenReturn(g);
        when(genomes.history("agt_s")).thenReturn(List.of(g));
        MonitorStats stats = new MonitorStats();
        String gene = base.nodes().get(1).geneId();
        stats.accept(MonitorEvent.of(SourceKind.NODE, "agt_s/" + gene, "agt_s", EventType.TASK_END, "ok").withMetrics("OK", 40, 0));
        when(bus.stats()).thenReturn(stats);
        when(bus.recent(anyInt())).thenReturn(List.of(MonitorEvent.of(SourceKind.AGENT, "agt_s", "agt_s", EventType.TASK_START, "run")));
        when(icons.iconFor(anyString(), anyString(), anyString()))
                .thenAnswer(inv -> new IconAsset("icon-" + inv.getArgument(2), 1, "n", inv.getArgument(2), "<svg/>", "preset"));
        when(store.project("p1")).thenReturn(new Project("p1", "P", null, ProjectPhase.DEPLOYED, "goal", "p1", "p1", "master-p1",
                null, null, now, now));
        when(topology.active("p1")).thenReturn(new TeamTopology("t1", "p1", 1, null, List.of(), List.of(),
                List.of(new TeamEdge("e1", List.of("master-p1"), List.of("agt_s"), null, null, ActivationPolicy.all(), true,
                        null, false, null)), null));
        LabTool tool = mock(LabTool.class);
        when(tool.id()).thenReturn("python-runner");
        when(tool.description()).thenReturn("py");
        when(labs.list()).thenReturn(List.of(tool));
        when(devices.list()).thenReturn(List.of(new DeviceInfo("scope1", "HARDWARE", "Microscope", "serial", "ONLINE", null,
                Set.of("agt_s"))));
        when(messages.inbox(eq("agt_s"), any(), anyInt())).thenReturn(List.of(
                new AgentMessage("m1", "t", "master-p1", "agt_s", "task", "e1", Map.of("q", 1), now)));
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("icons", icons);
        bf.addBean("devices", devices);
        mvc = MockMvcBuilders.standaloneSetup(
                new AgentController(agents, genomes, bus, bf.getBeanProvider(IconService.class)),
                new CanvasController(store, agents, genomes, topology, labs, messages, bus,
                        bf.getBeanProvider(DeviceRegistry.class), bf.getBeanProvider(IconService.class)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void agentDetailAggregatesGenomeStatsAndIcon() throws Exception {
        mvc.perform(get("/api/agents/agt_s")).andExpect(status().isOk())
                .andExpect(jsonPath("$.agent.id").value("agt_s"))
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.icon.iconId").value("icon-agent:sub"))
                .andExpect(jsonPath("$.genome.nodes.length()").value(4))
                .andExpect(jsonPath("$.nodeStats[1].total").value(1))
                .andExpect(jsonPath("$.nodeStats[1].avgLatencyMs").value(40.0))
                .andExpect(jsonPath("$.lineage[0].id").value("g1"));
        mvc.perform(get("/api/agents/agt_s/genomes")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value("g1"));
        mvc.perform(get("/api/agents/nope")).andExpect(status().isNotFound());
    }

    @Test
    void canvasAggregatesTeamResourcesPermissionsAndMessages() throws Exception {
        mvc.perform(get("/api/canvas/p1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.agents.length()").value(2))
                .andExpect(jsonPath("$.agents[0].iconId").value("icon-agent:master"))
                .andExpect(jsonPath("$.edges[?(@.type=='HIERARCHY')].to[0]").value("agt_s"))
                .andExpect(jsonPath("$.edges[?(@.type=='TOPOLOGY')].async").value(true))
                .andExpect(jsonPath("$.edges[?(@.type=='TOPOLOGY')].activation.kind").value("ALL"))
                .andExpect(jsonPath("$.resources[?(@.id=='device:scope1')].type").value("DEVICE"))
                .andExpect(jsonPath("$.resources[?(@.id=='memory:qdrant')].type").value("MEMORY"))
                .andExpect(jsonPath("$.permissions[?(@.resourceId=='device:scope1')].agentId").value("agt_s"))
                .andExpect(jsonPath("$.permissions[?(@.resourceId=='memory-scope:GROUP:p1')].access").value("READ_WRITE"))
                .andExpect(jsonPath("$.permissions[?(@.resourceId=='workspace:project')].access").value("READ"))
                .andExpect(jsonPath("$.recentMessages[0].messageId").value("m1"));
        mvc.perform(get("/api/canvas/missing")).andExpect(status().isNotFound());
    }

    @Test
    void builtInLabToolsMapToSoftwarePresets() {
        org.junit.jupiter.api.Assertions.assertEquals("software:python", CanvasController.labIconHint("python-runner"));
        org.junit.jupiter.api.Assertions.assertEquals("software:database", CanvasController.labIconHint("dataset-store"));
        org.junit.jupiter.api.Assertions.assertEquals("hardware:serial-device", CanvasController.labIconHint("device:sim-pipette"));
    }
}
