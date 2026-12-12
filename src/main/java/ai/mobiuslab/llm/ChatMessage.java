package ai.mobiuslab.llm;

import java.util.List;
import java.util.Objects;

/**
 * One chat message. {@code parts} is empty for plain text; when present it carries image parts that the
 * local Claude CLI reads from disk (multimodal calls).
 */
public record ChatMessage(Role role, String content, List<ContentPart> parts) {

    /** Max decoded bytes per image part. */
    public static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;
    /** Max image parts per message. */
    public static final int MAX_IMAGES = 4;

    /** Message author role. */
    public enum Role { SYSTEM, USER, ASSISTANT }

    /** One content part: text, or an image as a {@code data:image/...;base64,} URL. */
    public record ContentPart(String text, String imageUrl) {

        /** Text part. */
        public static ContentPart text(String text) {
            return new ContentPart(Objects.requireNonNull(text, "text"), null);
        }

        /** Image part from raw bytes and a MIME type such as {@code image/png}; rejects images over the cap. */
        public static ContentPart image(String mime, byte[] bytes) {
            if (mime == null || !mime.startsWith("image/")) {
                throw new IllegalArgumentException("not an image MIME type: " + mime);
            }
            if (bytes.length > MAX_IMAGE_BYTES) {
                throw new IllegalArgumentException("image too large: " + bytes.length + " > " + MAX_IMAGE_BYTES + " bytes");
            }
            return new ContentPart(null, "data:" + mime + ";base64," + java.util.Base64.getEncoder().encodeToString(bytes));
        }

        /** True for an image part. */
        public boolean isImage() {
            return imageUrl != null;
        }

        /** Decoded image bytes of an image part. */
        public byte[] imageBytes() {
            return java.util.Base64.getDecoder().decode(imageUrl.substring(imageUrl.indexOf(",") + 1));
        }

        /** File extension matching the part's MIME type, e.g. {@code .png}. */
        public String imageExtension() {
            String mime = imageUrl.substring("data:".length(), imageUrl.indexOf(';'));
            return "." + mime.substring(mime.indexOf('/') + 1).replace("jpeg", "jpg");
        }
    }

    public ChatMessage {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(content, "content");
        parts = parts == null ? List.of() : List.copyOf(parts);
        if (parts.stream().filter(ContentPart::isImage).count() > MAX_IMAGES) {
            throw new IllegalArgumentException("too many images (max " + MAX_IMAGES + ")");
        }
    }

    /** Plain text message. */
    public ChatMessage(Role role, String content) {
        this(role, content, List.of());
    }

    /** System message. */
    public static ChatMessage system(String text) {
        return new ChatMessage(Role.SYSTEM, text);
    }

    /** User message. */
    public static ChatMessage user(String text) {
        return new ChatMessage(Role.USER, text);
    }

    /** User message with a question and images; {@code content} keeps the text for accounting. */
    public static ChatMessage userWithImages(String text, List<ContentPart> images) {
        List<ContentPart> all = new java.util.ArrayList<>(images.size() + 1);
        all.add(ContentPart.text(text));
        all.addAll(images);
        return new ChatMessage(Role.USER, text, all);
    }

    /** Assistant message. */
    public static ChatMessage assistant(String text) {
        return new ChatMessage(Role.ASSISTANT, text);
    }
}
