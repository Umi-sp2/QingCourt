package campus.knowledge;

import java.util.List;

public record RuleChunk(String chunkId, String sectionTitle, List<String> keywords, String content) {
    public RuleChunk {
        keywords = List.copyOf(keywords);
    }
}
