import java.util.Map;

/** One scored showcase site: the cache centre in block coordinates and the numbers behind its score. */
record Candidate(String archetype, long seed, int x, int z, double score, boolean passed, Map<String, Double> metrics) {
}
