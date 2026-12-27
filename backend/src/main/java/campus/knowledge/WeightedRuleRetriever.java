package campus.knowledge;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

@Component
@ConditionalOnProperty(name = "campus.retriever", havingValue = "weighted", matchIfMissing = true)
public class WeightedRuleRetriever implements RuleRetriever {
    private static final Pattern SECTION = Pattern.compile(
            "(?ms)^## (R\\d+) (.+?)\\R关键词：([^\\r\\n]+)\\R(.+?)(?=^## |\\z)");
    private final List<Indexed> index;
    private final Map<String, Integer> frequency = new HashMap<>();
    private final double threshold;

    private record Indexed(RuleChunk chunk, Set<String> title, Set<String> keywords, Set<String> body) {}

    public WeightedRuleRetriever(@Value("${campus.rules.threshold:3.4}") double threshold) throws IOException {
        this.threshold = threshold;
        String document = new ClassPathResource("rules.md").getContentAsString(StandardCharsets.UTF_8);
        Set<String> ids = new HashSet<>();
        List<Indexed> parsed = new ArrayList<>();
        var sections = SECTION.matcher(document);
        while (sections.find()) {
            RuleChunk fragment = new RuleChunk(sections.group(1), sections.group(2).strip(),
                    List.of(sections.group(3).split("、")), sections.group(4).strip());
            if (!ids.add(fragment.chunkId()) || fragment.content().isBlank()) {
                throw new IllegalStateException("条款编号重复或正文为空：" + fragment.chunkId());
            }
            var entry = new Indexed(fragment, grams(fragment.sectionTitle()),
                    grams(sections.group(3)), grams(fragment.content()));
            parsed.add(entry);
            Set<String> unique = new HashSet<>(entry.body());
            unique.addAll(entry.title());
            unique.addAll(entry.keywords());
            unique.forEach(term -> frequency.merge(term, 1, Integer::sum));
        }
        if (parsed.isEmpty()) throw new IllegalStateException("未读取到有效条款");
        this.index = List.copyOf(parsed);
    }

    private static Set<String> grams(String text) {
        Set<String> terms = new HashSet<>();
        for (String word : text.split("[^\\p{IsHan}]+")) {
            for (int offset = 0; offset + 2 <= word.length(); offset++) {
                terms.add(word.substring(offset, offset + 2));
            }
        }
        return terms;
    }

    private double score(Indexed entry, Set<String> terms, String question) {
        // 中文二元词项按文档频率降权，标题、关键词与完整短语的权重高于正文。
        double total = 0;
        for (String term : terms) {
            double idf = Math.log((index.size() + 1.0) / (1 + frequency.getOrDefault(term, 0)));
            if (entry.title().contains(term)) total += idf * 1.2;
            if (entry.keywords().contains(term)) total += idf;
            if (entry.body().contains(term)) total += idf * 0.32;
        }
        int longest = entry.chunk().keywords().stream().filter(question::contains)
                .mapToInt(String::length).max().orElse(0);
        return Math.round((total + longest * 1.7) * 1000) / 1000.0;
    }

    @Override
    public List<RuleHit> search(String query, int limit) {
        if (query == null || query.isBlank() || limit <= 0) return List.of();
        Set<String> terms = grams(query);
        if (query.matches(".*(羽毛球|网球|篮球|乒乓|场馆|球馆).*(在哪|在哪儿|怎么去|地址).*")) {
            terms.addAll(grams("场馆位置"));
        }
        List<RuleHit> ranked = index.stream()
                .map(entry -> new RuleHit(entry.chunk(), score(entry, terms, query)))
                .filter(hit -> hit.score() > 0)
                .sorted(Comparator.comparingDouble(RuleHit::score).reversed()
                        .thenComparing(hit -> hit.chunk().chunkId()))
                .limit(limit).toList();
        // 较弱的相关条目只参与相对排序，回答只引用达到阈值的首条。
        return ranked.isEmpty() || ranked.getFirst().score() < threshold ? List.of() : ranked;
    }
}
