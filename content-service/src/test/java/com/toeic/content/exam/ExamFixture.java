package com.toeic.content.exam;

import com.toeic.content.importing.core.Sha256;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.imageio.ImageIO;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

final class ExamFixture {
    static final JsonMapper JSON = new JsonMapper();
    static final byte[] IMAGE = image();
    static final byte[] AUDIO = audio();

    private ExamFixture() {}

    static ObjectNode manifest(int revision) throws IOException {
        var manifest = JSON.createObjectNode().put("manifestVersion", 1).put("slug", "exam-fixture")
                .put("title", "Exam fixture " + revision).put("tier", "FREE").put("revision", revision)
                .put("theme", "Testing").put("source", "Synthetic fixture").put("license", "CC0");
        var sections = manifest.putArray("sections");
        int position = 0;
        for (int part = 1; part <= 7; part++) {
            var groups = sections.addObject().put("part", part).putArray("groups");
            int count = new int[] {6, 25, 13, 10, 30, 4, 15}[part - 1];
            for (int index = 0; index < count; index++) {
                String kind = switch (part) {
                    case 1 -> "photo";
                    case 2, 5 -> "item";
                    case 3 -> "conversation";
                    case 4 -> "talk";
                    case 6 -> "single";
                    default -> index < 10 ? "single" : index < 12 ? "double" : "triple";
                };
                var group = groups.addObject().put("groupKey", "g" + index).put("kind", kind);
                var docs = group.putArray("documents");
                if (part <= 4) {
                    var doc = docs.addObject().put("docKey", "audio").put("kind", "audio")
                            .put("transcript", "Private transcript");
                    provenance(doc, "clip.mp3", AUDIO);
                    doc.putArray("voices").add("M");
                }
                if (part == 1) {
                    var image = docs.addObject().put("docKey", "image").put("kind", "image")
                            .put("imagePrompt", "A diagram").put("altText", "A diagram");
                    provenance(image, "photo.png", IMAGE);
                }
                if (part >= 6) {
                    int documents = kind.equals("single") ? 1 : kind.equals("double") ? 2 : 3;
                    for (int d = 0; d < documents; d++) {
                        String body = part == 6 ? "Sample [" + (position + 1) + "] [" + (position + 2)
                                + "] [" + (position + 3) + "] [" + (position + 4) + "]" : "Sample text";
                        docs.addObject().put("docKey", "text" + d).put("kind", "text").put("body", body);
                    }
                }
                int questions = switch (part) {
                    case 3, 4 -> 3;
                    case 6 -> 4;
                    case 7 -> index < 9 ? 3 : index == 9 ? 2 : 5;
                    default -> 1;
                };
                var items = group.putArray("questions");
                for (int i = 0; i < questions; i++) {
                    var choices = items.addObject().put("examPosition", ++position).put("prompt", "Question " + position)
                            .put("correct", "A").put("explanation", "Explanation").putObject("choices");
                    for (char option = 'A'; option <= (part == 2 ? 'C' : 'D'); option++) {
                        choices.put(String.valueOf(option), part == 1 ? "Statement (" + option + ")" : "Choice " + option);
                    }
                }
            }
        }
        return manifest;
    }

    private static void provenance(ObjectNode doc, String ref, byte[] payload) throws IOException {
        doc.put("assetRef", ref).put("source", "Synthetic fixture").put("license", "CC0")
                .put("sha256", Sha256.digest(new ByteArrayInputStream(payload)).sha256());
    }

    private static byte[] audio() {
        var bytes = new byte[417 * 20];
        for (int offset = 0; offset < bytes.length; offset += 417) {
            bytes[offset] = (byte) 0xff;
            bytes[offset + 1] = (byte) 0xfb;
            bytes[offset + 2] = (byte) 0x90;
        }
        return bytes;
    }

    private static byte[] image() {
        try {
            var bytes = new ByteArrayOutputStream();
            if (!ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "png", bytes)) {
                throw new IllegalStateException("PNG writer unavailable");
            }
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
