package ai.mobiuslab.safety;

/** Categories of actions that must pass the safety gate before execution. */
public enum ActionKind {
    SHELL_EXEC,
    CODE_EXEC,
    FILE_WRITE,
    FILE_DELETE,
    NETWORK,
    PROMPT_CHANGE,
    GENOME_CHANGE,
    AGENT_CREATE,
    AGENT_DELETE,
    PERMISSION_CHANGE,
    TOPOLOGY_CHANGE,
    FRONTEND_CHANGE,
    MEMORY_SHARED_WRITE,
    CRITERIA_CHANGE,
    LAB_TOOL_REGISTER,
    /** Acquire operation rights on external hardware or software (always needs user consent). */
    DEVICE_CONNECT,
    /** Send one command to a connected device / external software through its driver. */
    DEVICE_COMMAND,
    /** Create or replace a visual asset (SVG icon) shown in the UI. */
    UI_ASSET_CHANGE,
    /** Write into the user's project folder (outside the platform workspaces). */
    PROJECT_FILE_WRITE,
    /** Create a new agent-written code module (script + catalog entry). */
    CODE_MODULE_CREATE,
    /** Read a workspace file whose bytes leave the platform (e.g. an image sent to a model); target is the file path. */
    WORKSPACE_READ,
    /** Export platform data (e.g. evolution traces as training data) out of the platform; target names the dataset. */
    DATA_EXPORT
}
