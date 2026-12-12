package ai.mobiuslab.master;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration of the master agent module ({@code mobius.master}). */
@ConfigurationProperties(prefix = "mobius.master")
public record MasterProperties(String plannerModel, String committeeModel, String diverseModel, String subAgentModel,
                               long minHoldMillis, Duration councilTimeout, Duration researchTimeout, int fetchCapBytes,
                               String searchModel, int conversationWindow, Boolean teamEvolutionEnabled,
                               java.util.List<String> defaultSubAgentLabs, Integer pilotMaxCalls,
                               Integer pilotSampleSize) {

    /** Fills in-code defaults. */
    public MasterProperties {
        if (plannerModel == null) {
            plannerModel = "opus";
        }
        if (committeeModel == null) {
            committeeModel = "opus";
        }
        if (diverseModel == null) {
            diverseModel = "sonnet";
        }
        if (subAgentModel == null) {
            subAgentModel = "sonnet";
        }
        if (minHoldMillis <= 0) {
            minHoldMillis = 1500;
        }
        if (councilTimeout == null) {
            councilTimeout = Duration.ofSeconds(90);
        }
        if (researchTimeout == null) {
            researchTimeout = Duration.ofMinutes(3);
        }
        if (fetchCapBytes <= 0) {
            fetchCapBytes = 50 * 1024;
        }
        if (searchModel == null) {
            searchModel = "haiku";
        }
        if (conversationWindow <= 0) {
            conversationWindow = 40;
        }
        if (teamEvolutionEnabled == null) {
            teamEvolutionEnabled = true;
        }
        if (pilotMaxCalls == null || pilotMaxCalls < 0) {
            pilotMaxCalls = 24;
        }
        if (pilotSampleSize == null || pilotSampleSize <= 0) {
            pilotSampleSize = 6;
        }
        defaultSubAgentLabs = defaultSubAgentLabs == null
                ? java.util.List.of("python-runner", "dataset-store", "web-search", "vision.describe")
                : java.util.List.copyOf(defaultSubAgentLabs);
    }

    /** All defaults. */
    public static MasterProperties defaults() {
        return new MasterProperties(null, null, null, null, 0, null, null, 0, null, 0, null, null, null, null);
    }
}
