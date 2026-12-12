package ai.mobiuslab.agent;

/**
 * Unforgeable token proving the holder is a registered master agent; only {@link AgentFactoryImpl} can
 * mint it (package-private constructor) and it is validated by identity on every factory call.
 */
public final class FactoryCapability {

    private final String masterAgentId;

    FactoryCapability(String masterAgentId) {
        this.masterAgentId = masterAgentId;
    }

    /** Master agent this capability was issued to. */
    public String masterAgentId() {
        return masterAgentId;
    }

    @Override
    public String toString() {
        return "FactoryCapability[" + masterAgentId + "]";
    }
}
