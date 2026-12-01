package org.agty.aiassistant.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.agty.aiassistant.chat.RequestOptions.Attachment;
import java.nio.file.Path;
import java.util.*;

/** Interleave images with their surrounding user text in App Server input order. */
final class ImageInput {
    private record Positioned(int offset, Attachment attachment) { }

    static JsonArray compose(String prompt, List<Attachment> attachments, Map<Attachment, Path> paths) {
        var positioned = new ArrayList<Positioned>();
        for (var attachment : attachments) {
            if (attachment.marker().isEmpty()) continue;
            int offset = prompt.lastIndexOf(attachment.marker());
            if (offset < 0) throw new IllegalArgumentException("В тексте отсутствует метка изображения: " + attachment.marker());
            positioned.add(new Positioned(offset, attachment));
        }
        positioned.sort(Comparator.comparingInt(Positioned::offset));
        var input = new JsonArray();
        int cursor = 0;
        for (var item : positioned) {
            int end = item.offset() + item.attachment().marker().length();
            text(input, prompt.substring(cursor, end));
            image(input, paths.get(item.attachment()));
            cursor = end;
        }
        text(input, prompt.substring(cursor));
        for (var attachment : attachments) if (attachment.marker().isEmpty()) image(input, paths.get(attachment));
        return input;
    }

    private static void text(JsonArray input, String text) {
        if (text.isEmpty()) return;
        var item = new JsonObject(); item.addProperty("type", "text"); item.addProperty("text", text); input.add(item);
    }

    private static void image(JsonArray input, Path path) {
        Objects.requireNonNull(path, "Image path must be verified before composing input");
        var item = new JsonObject(); item.addProperty("type", "localImage"); item.addProperty("path", path.toString()); input.add(item);
    }
}
