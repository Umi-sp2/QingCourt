package campus.knowledge;

import java.util.List;

/** 实现可替换为向量或混合检索，空列表表示没有足够依据。 */
public interface RuleRetriever {
    List<RuleHit> search(String query, int limit);

    default List<RuleHit> topThree(String query) {
        return search(query, 3);
    }
}
