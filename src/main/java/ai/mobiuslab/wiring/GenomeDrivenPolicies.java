package ai.mobiuslab.wiring;

import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceLabTool;
import ai.mobiuslab.device.DeviceService;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeActivatedEvent;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.TriggerSpec;
import ai.mobiuslab.genome.WorkspaceSpec;
import ai.mobiuslab.topology.TriggerScheduler;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;

import java.time.Duration;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * Glue that turns each agent's active genome into runtime policy: which memory backend it uses,
 * whose workspace it works in, which lab tools it may call, and which trigger is mounted. Active
 * genomes are cached and invalidated on {@link GenomeActivatedEvent}.
 */
@Configuration
public class GenomeDrivenPolicies {

    private static final Logger log = LoggerFactory.getLogger(GenomeDrivenPolicies.class);

    private final GenomeService genomes;
    private final TriggerScheduler triggers;
    private final ObjectProvider<DeviceService> devices;
    private final ai.mobiuslab.runtime.RunningGenomes running;
    private final Cache<String, Optional<Genome>> activeCache = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(10)).build();

    /** Creates the policies; collaborators are resolved lazily to avoid wiring cycles. */
    public GenomeDrivenPolicies(@Lazy GenomeService genomes, @Lazy TriggerScheduler triggers,
                                ObjectProvider<DeviceService> devices,
                                @Lazy ai.mobiuslab.runtime.RunningGenomes running) {
        this.genomes = genomes;
        this.triggers = triggers;
        this.devices = devices;
        this.running = running;
    }

    /** Agent id to memory backend id, from {@code MemorySpec.backend} (default "obsidian"). */
    @Bean(name = "memoryBackendResolver")
    public Function<String, String> memoryBackendResolver() {
        return agentId -> active(agentId).map(g -> g.memory().backend()).orElse("obsidian");
    }

    /** Agent id to the agent whose workspace it uses ({@code WorkspaceSpec.SHARED_WITH}). */
    @Bean(name = "workspaceOwnerResolver")
    public Function<String, String> workspaceOwnerResolver() {
        return agentId -> active(agentId)
                .filter(g -> g.workspace().mode() == WorkspaceSpec.Mode.SHARED_WITH && g.workspace().shareWithAgentId() != null)
                .map(g -> g.workspace().shareWithAgentId())
                .orElse(agentId);
    }

    /**
     * (agentId, toolId) policy. {@code device:<id>} tools are allowed iff the agent holds an active GRANTED
     * device grant (which already encodes safety review + user consent); other tools iff the genome currently
     * running for the agent lists them (evolution candidates) or its active genome does. Unknown agents are denied.
     */
    @Bean(name = "labPermission")
    public BiPredicate<String, String> labPermission() {
        return (agentId, toolId) -> {
            if (toolId != null && toolId.startsWith(DeviceLabTool.PREFIX)) {
                DeviceService svc = devices == null ? null : devices.getIfAvailable();
                boolean granted = svc != null && svc.hasActiveGrant(toolId.substring(DeviceLabTool.PREFIX.length()), agentId);
                if (!granted) {
                    log.info("lab permission denied agent={} tool={} (no active device grant)", agentId, toolId);
                }
                return granted;
            }
            if (running != null && running.permits(agentId, toolId)) {
                return true;
            }
            Optional<Genome> g = active(agentId);
            boolean allowed = g.map(x -> x.permissions() != null
                    && (x.permissions().labs().contains(toolId) || x.permissions().tools().contains(toolId))).orElse(false);
            if (!allowed) {
                log.info("lab permission denied agent={} tool={} (genome {})", agentId, toolId, g.map(Genome::id).orElse("none"));
            }
            return allowed;
        };
    }

    /** Re-mounts the agent's trigger whenever its active genome changes; unmounts when none is active. */
    @EventListener
    public void onGenomeActivated(GenomeActivatedEvent event) {
        activeCache.invalidate(event.agentId());
        try {
            if (event.genomeId() == null) {
                triggers.unmount(event.agentId());
                return;
            }
            TriggerSpec spec = genomes.get(event.genomeId()).trigger();
            if (spec.kind() == TriggerSpec.Kind.ON_DEMAND) {
                triggers.unmount(event.agentId());
            } else {
                triggers.mount(event.agentId(), spec);
            }
        } catch (RuntimeException e) {
            log.error("trigger re-mount failed for agent {} genome {}: {}", event.agentId(), event.genomeId(), e.getMessage());
        }
    }

    private Optional<Genome> active(String agentId) {
        return activeCache.get(agentId, id -> {
            try {
                return Optional.ofNullable(genomes.active(id));
            } catch (MobiusException e) {
                return Optional.empty();
            }
        });
    }
}
