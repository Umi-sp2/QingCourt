package campus.knowledge;

public record RuleHit(RuleChunk chunk, double score) {
    public String citation() {
        return chunk.chunkId() + " " + chunk.sectionTitle();
    }
}
