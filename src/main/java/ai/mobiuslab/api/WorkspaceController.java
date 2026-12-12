package ai.mobiuslab.api;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.workspace.WorkspaceArea;
import ai.mobiuslab.workspace.WorkspaceManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/** Read-only file browser over agent and shared workspaces. */
@RestController
public class WorkspaceController {

    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(5);

    private final WorkspaceManager workspaces;
    private final ApiProperties props;

    public WorkspaceController(WorkspaceManager workspaces, ApiProperties props) {
        this.workspaces = workspaces;
        this.props = props;
    }

    /** File preview: text content up to the preview limit, or metadata only for binary files. */
    public record FilePreview(String path, long size, long modifiedEpochMs, boolean binary, boolean truncated,
                              String content) {
    }

    /** Lists a directory of a workspace area. */
    @GetMapping("/api/workspace/files")
    public List<WorkspaceManager.FileEntry> files(@RequestParam(defaultValue = "SHARED") WorkspaceArea area,
                                                  @RequestParam(required = false) String agentId,
                                                  @RequestParam(defaultValue = "") String dir) {
        requireAgent(area, agentId);
        return workspaces.list(agentId, area, dir);
    }

    /** Previews one file. */
    @GetMapping("/api/workspace/file")
    public FilePreview file(@RequestParam(defaultValue = "SHARED") WorkspaceArea area,
                            @RequestParam(required = false) String agentId,
                            @RequestParam String path) {
        requireAgent(area, agentId);
        Path file = workspaces.resolve(agentId, area, path);
        if (area == WorkspaceArea.SHARED) {
            return workspaces.withSharedRead(path, LOCK_TIMEOUT, () -> preview(path, file));
        }
        return preview(path, file);
    }

    private FilePreview preview(String relative, Path file) {
        if (!Files.isRegularFile(file)) {
            throw MobiusException.notFound("file", relative);
        }
        try {
            long size = Files.size(file);
            long modified = Files.getLastModifiedTime(file).toMillis();
            int limit = props.filePreviewBytes();
            byte[] bytes;
            try (InputStream in = Files.newInputStream(file)) {
                bytes = in.readNBytes(limit);
            }
            boolean truncated = size > bytes.length;
            String text = decodeText(bytes, truncated);
            if (text == null) {
                return new FilePreview(relative, size, modified, true, false, null);
            }
            return new FilePreview(relative, size, modified, false, truncated, text);
        } catch (IOException e) {
            throw new MobiusException(ErrorCode.INTERNAL, "cannot read workspace file " + relative, e);
        }
    }

    /** Decodes UTF-8 text; null when the bytes look binary. */
    static String decodeText(byte[] bytes, boolean truncated) {
        for (byte b : bytes) {
            if (b == 0) {
                return null;
            }
        }
        // when truncated, a multi-byte character may be cut at the boundary: retry dropping up to 3 bytes
        int attempts = truncated ? 4 : 1;
        for (int drop = 0; drop < attempts && drop <= bytes.length; drop++) {
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes, 0, bytes.length - drop)).toString();
            } catch (CharacterCodingException e) {
                // try a shorter prefix
            }
        }
        return null;
    }

    private static void requireAgent(WorkspaceArea area, String agentId) {
        if (area != WorkspaceArea.SHARED && (agentId == null || agentId.isBlank())) {
            throw MobiusException.invalid("agentId is required for the " + area + " area");
        }
    }
}
