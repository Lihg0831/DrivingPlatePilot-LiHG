package com.jiakao.ydt.rag.doc;

import java.util.List;
import java.util.Objects;

/**
 * Structured plain-text representation extracted from an uploaded document.
 */
public record ParsedDocument(
        String fileType,
        String fileSha256,
        List<Section> sections
) {

    public ParsedDocument {
        fileType = Objects.requireNonNull(fileType, "fileType");
        fileSha256 = Objects.requireNonNull(fileSha256, "fileSha256");
        sections = List.copyOf(sections == null ? List.of() : sections);
    }

    public record Section(String heading, String text) {
        public Section {
            heading = heading == null ? "" : heading.trim();
            text = text == null ? "" : text.trim();
        }
    }
}
