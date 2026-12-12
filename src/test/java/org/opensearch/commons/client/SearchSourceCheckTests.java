/*
 * Copyright OpenSearch Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.opensearch.commons.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.opensearch.common.unit.TimeValue;
import org.opensearch.core.ParseField;
import org.opensearch.index.query.BoolQueryBuilder;
import org.opensearch.index.query.ConstantScoreQueryBuilder;
import org.opensearch.index.query.DisMaxQueryBuilder;
import org.opensearch.index.query.GeoShapeQueryBuilder;
import org.opensearch.index.query.MoreLikeThisQueryBuilder;
import org.opensearch.index.query.QueryBuilder;
import org.opensearch.index.query.QueryBuilders;
import org.opensearch.index.query.TermQueryBuilder;
import org.opensearch.index.query.TermsQueryBuilder;
import org.opensearch.index.query.WrapperQueryBuilder;
import org.opensearch.indices.TermsLookup;
import org.opensearch.script.Script;
import org.opensearch.search.aggregations.AggregationBuilders;
import org.opensearch.search.builder.PointInTimeBuilder;
import org.opensearch.search.builder.SearchSourceBuilder;
import org.opensearch.search.collapse.CollapseBuilder;
import org.opensearch.search.fetch.subphase.highlight.HighlightBuilder;
import org.opensearch.search.rescore.QueryRescorerBuilder;
import org.opensearch.search.slice.SliceBuilder;
import org.opensearch.search.sort.NestedSortBuilder;
import org.opensearch.search.sort.SortBuilders;
import org.opensearch.search.sort.SortOrder;
import org.opensearch.search.suggest.SuggestBuilder;
import org.opensearch.search.suggest.SuggestBuilders;

/** Tests the checks that {@link SearchSourceCheck} applies to a search source that a user supplies. */
public class SearchSourceCheckTests {

    private static Optional<String> refusedPart(SearchSourceBuilder source) {
        return SearchSourceCheck.defaults().refusedPart(source);
    }

    private static Optional<String> refusedWithAggregations(SearchSourceBuilder source) {
        Set<String> keys = new HashSet<>(SearchSourceCheck.DEFAULT_SOURCE_KEYS);
        keys.add("aggregations");
        keys.add("post_filter");
        return SearchSourceCheck
            .of(keys, SearchSourceCheck.DEFAULT_LEAF_QUERIES, SearchSourceCheck.DEFAULT_AGGREGATIONS)
            .refusedPart(source);
    }

    private static TermsQueryBuilder lookup() {
        return new TermsQueryBuilder("name", new TermsLookup("other", "1", "vals"));
    }

    private static SearchSourceBuilder query(QueryBuilder query) {
        return new SearchSourceBuilder().query(query);
    }

    /** No source and an empty source are accepted. */
    @Test
    public void testAnEmptySourceIsAccepted() {
        assertTrue(refusedPart(null).isEmpty());
        assertTrue(refusedPart(new SearchSourceBuilder()).isEmpty());
    }

    /** The shapes the docs and the test scripts use are accepted, with every accepted source field set. */
    @Test
    public void testTheDocumentedSearchesAreAccepted() {
        SearchSourceBuilder source = new SearchSourceBuilder()
            .query(
                QueryBuilders
                    .boolQuery()
                    .must(QueryBuilders.termQuery("type", "HYBRID_OPTIMIZER"))
                    .must(QueryBuilders.termQuery("status", "COMPLETED"))
            )
            .from(10)
            .size(10)
            .sort(SortBuilders.fieldSort("timestamp").order(SortOrder.DESC))
            .sort(SortBuilders.scoreSort())
            .fetchSource(null, new String[] { "results" })
            .trackTotalHitsUpTo(1000)
            .timeout(TimeValue.timeValueSeconds(5));
        assertTrue(refusedPart(source).isEmpty());
    }

    /** Each accepted query type is accepted, alone and inside bool, constant_score and dis_max. */
    @Test
    public void testEachAcceptedQueryTypeIsAccepted() {
        QueryBuilder[] accepted = {
            QueryBuilders.matchAllQuery(),
            new org.opensearch.index.query.MatchNoneQueryBuilder(),
            QueryBuilders.matchQuery("f", "v"),
            QueryBuilders.matchPhraseQuery("f", "v"),
            QueryBuilders.matchPhrasePrefixQuery("f", "v"),
            QueryBuilders.multiMatchQuery("v", "f", "g"),
            QueryBuilders.termQuery("f", "v"),
            QueryBuilders.termsQuery("f", "a", "b"),
            QueryBuilders.rangeQuery("f").gte(1),
            QueryBuilders.existsQuery("f"),
            QueryBuilders.idsQuery().addIds("1"),
            QueryBuilders.prefixQuery("f", "v"),
            QueryBuilders.wildcardQuery("f", "v*"),
            QueryBuilders.queryStringQuery("f:v"),
            QueryBuilders.simpleQueryStringQuery("v") };
        for (QueryBuilder query : accepted) {
            assertTrue(refusedPart(query(query)).isEmpty(), query.getName());
            assertTrue(refusedPart(query(QueryBuilders.boolQuery().filter(query))).isEmpty(), query.getName());
            assertTrue(refusedPart(query(new ConstantScoreQueryBuilder(query))).isEmpty(), query.getName());
            assertTrue(refusedPart(query(new DisMaxQueryBuilder().add(query))).isEmpty(), query.getName());
        }
    }

    /** A terms lookup is refused, also nested in every clause of bool and in constant_score and dis_max. */
    @Test
    public void testATermsLookupIsRefusedWherever() {
        assertEquals("terms query with a lookup", refusedPart(query(lookup())).orElseThrow());
        BoolQueryBuilder[] bools = {
            QueryBuilders.boolQuery().must(lookup()),
            QueryBuilders.boolQuery().should(lookup()),
            QueryBuilders.boolQuery().mustNot(lookup()),
            QueryBuilders.boolQuery().filter(lookup()),
            QueryBuilders.boolQuery().filter(QueryBuilders.boolQuery().must(QueryBuilders.matchAllQuery()).should(lookup())) };
        for (BoolQueryBuilder bool : bools) {
            assertTrue(refusedPart(query(bool)).isPresent(), bool.toString());
        }
        assertTrue(refusedPart(query(new ConstantScoreQueryBuilder(lookup()))).isPresent());
        assertTrue(refusedPart(query(new DisMaxQueryBuilder().add(QueryBuilders.matchAllQuery()).add(lookup()))).isPresent());
    }

    /** Query types outside the list are refused by name, including ones that are rewritten into another query. */
    @Test
    public void testOtherQueryTypesAreRefused() {
        QueryBuilder[] refused = {
            new MoreLikeThisQueryBuilder(new String[] { "f" }, new String[] { "text" }, null),
            new WrapperQueryBuilder("{\"match_all\":{}}"),
            new org.opensearch.index.query.TemplateQueryBuilder(Map.of("match_all", Map.of())),
            QueryBuilders.nestedQuery("p", QueryBuilders.matchAllQuery(), org.apache.lucene.search.join.ScoreMode.None),
            QueryBuilders.functionScoreQuery(QueryBuilders.matchAllQuery()),
            QueryBuilders.scriptQuery(new Script("true")),
            QueryBuilders.fuzzyQuery("f", "v"),
            QueryBuilders.regexpQuery("f", "v.*") };
        for (QueryBuilder query : refused) {
            assertEquals("query [" + query.getName() + "]", refusedPart(query(query)).orElseThrow());
            assertTrue(refusedPart(query(QueryBuilders.boolQuery().must(query))).isPresent(), query.getName());
        }
    }

    /** A subclass of an accepted query type, as a plugin could register, is refused. */
    @Test
    public void testASubclassOfAnAcceptedQueryIsRefused() {
        TermQueryBuilder subclass = new TermQueryBuilder("f", "v") {
        };
        assertTrue(refusedPart(query(subclass)).isPresent());
    }

    /** Every source field outside the list is refused. */
    @Test
    public void testOtherSourceFieldsAreRefused() {
        SearchSourceBuilder[] refused = {
            new SearchSourceBuilder().postFilter(QueryBuilders.matchAllQuery()),
            new SearchSourceBuilder().aggregation(AggregationBuilders.terms("t").field("f")),
            new SearchSourceBuilder().addRescorer(new QueryRescorerBuilder(QueryBuilders.matchAllQuery())),
            new SearchSourceBuilder().suggest(new SuggestBuilder().addSuggestion("s", SuggestBuilders.termSuggestion("f").text("v"))),
            new SearchSourceBuilder().highlighter(new HighlightBuilder().field("f")),
            new SearchSourceBuilder().collapse(new CollapseBuilder("f")),
            new SearchSourceBuilder().scriptField("s", new Script("1")),
            new SearchSourceBuilder().pipeline("my-pipeline"),
            new SearchSourceBuilder().minScore(1f),
            new SearchSourceBuilder().explain(true),
            new SearchSourceBuilder().storedField("f"),
            new SearchSourceBuilder().docValueField("f"),
            new SearchSourceBuilder().indexBoost("i", 2f),
            new SearchSourceBuilder().searchAfter(new Object[] { 1 }),
            new SearchSourceBuilder().terminateAfter(5),
            new SearchSourceBuilder().profile(true) };
        for (SearchSourceBuilder source : refused) {
            assertTrue(refusedPart(source).isPresent(), source.toString());
        }
    }

    /** An inline search pipeline is refused. */
    @Test
    public void testAnInlineSearchPipelineIsRefused() {
        SearchSourceBuilder source = new SearchSourceBuilder()
            .searchPipelineSource(
                Map.of("request_processors", java.util.List.of(Map.of("filter_query", Map.of("query", Map.of("match_all", Map.of())))))
            );
        assertEquals("source field [search_pipeline]", refusedPart(source).orElseThrow());
    }

    /** Sorts other than a plain field or the score are refused, and so is a nested field sort, which carries a filter. */
    @Test
    public void testOnlyPlainSortsAreAccepted() {
        SearchSourceBuilder[] refused = {
            new SearchSourceBuilder()
                .sort(SortBuilders.scriptSort(new Script("1"), org.opensearch.search.sort.ScriptSortBuilder.ScriptSortType.NUMBER)),
            new SearchSourceBuilder().sort(SortBuilders.geoDistanceSort("loc", 0, 0)),
            new SearchSourceBuilder().sort(SortBuilders.fieldSort("f").setNestedSort(new NestedSortBuilder("p").setFilter(lookup()))),
            new SearchSourceBuilder().sort(SortBuilders.fieldSort("f").setNestedSort(new NestedSortBuilder("p"))) };
        for (SearchSourceBuilder source : refused) {
            assertTrue(refusedPart(source).isPresent(), source.toString());
        }
    }

    /** Source fields that only change what a hit carries, or how the search is run, are refused too. */
    @Test
    public void testFetchAndExecutionFieldsAreRefused() {
        Map<String, SearchSourceBuilder> refused = new java.util.LinkedHashMap<>();
        refused.put("pit", new SearchSourceBuilder().pointInTimeBuilder(new PointInTimeBuilder("id")));
        refused.put("slice", new SearchSourceBuilder().slice(new SliceBuilder(0, 2)));
        refused.put("ext", new SearchSourceBuilder().ext(java.util.List.of(new TestExt())));
        refused.put("derived", new SearchSourceBuilder().derivedField("d", "keyword", new Script("emit('x')")));
        refused.put("version", new SearchSourceBuilder().version(true));
        refused.put("seq_no_primary_term", new SearchSourceBuilder().seqNoAndPrimaryTerm(true));
        refused.put("track_scores", new SearchSourceBuilder().trackScores(true));
        refused.put("stats", new SearchSourceBuilder().stats(java.util.List.of("group")));
        refused.put("include_named_queries_score", new SearchSourceBuilder().includeNamedQueriesScores(true));
        refused.put("verbose_pipeline", new SearchSourceBuilder().verbosePipeline(true));
        refused.forEach((field, source) -> assertEquals("source field [" + field + "]", refusedPart(source).orElse("accepted"), field));
    }

    /** Empty parts have no effect and are accepted; the same parts with content are refused. */
    @Test
    public void testEmptyPartsOfAParsedSourceAreAccepted() throws java.io.IOException {
        for (String json : new String[] { "{\"sort\":[]}", "{\"aggs\":{}}", "{\"ext\":{}}" }) {
            assertTrue(refusedPart(parse(json)).isEmpty(), json);
        }
        assertEquals("source field [aggregations]", refusedPart(parse("{\"aggs\":{\"t\":{\"terms\":{\"field\":\"f\"}}}}")).orElseThrow());
    }

    /** Both clauses of a boosting query are walked. */
    @Test
    public void testABoostingQueryIsWalked() {
        assertTrue(
            refusedPart(query(QueryBuilders.boostingQuery(QueryBuilders.matchAllQuery(), QueryBuilders.termQuery("f", "v")))).isEmpty()
        );
        assertEquals(
            "terms query with a lookup",
            refusedPart(query(QueryBuilders.boostingQuery(QueryBuilders.matchAllQuery(), lookup()))).orElseThrow()
        );
        assertEquals(
            "terms query with a lookup",
            refusedPart(query(QueryBuilders.boostingQuery(lookup(), QueryBuilders.matchAllQuery()))).orElseThrow()
        );
    }

    /** The default check refuses aggregations and a post filter, as source fields. */
    @Test
    public void testTheDefaultCheckRefusesAggregationsAndAPostFilter() {
        assertEquals(
            "source field [aggregations]",
            refusedPart(new SearchSourceBuilder().aggregation(AggregationBuilders.terms("t").field("f"))).orElseThrow()
        );
        assertEquals(
            "source field [post_filter]",
            refusedPart(new SearchSourceBuilder().postFilter(QueryBuilders.matchAllQuery())).orElseThrow()
        );
    }

    /** With aggregations and a post filter accepted, the accepted aggregation types and plain queries pass. */
    @Test
    public void testAcceptedAggregationsAndPostFilterPass() {
        SearchSourceBuilder source = new SearchSourceBuilder()
            .query(QueryBuilders.matchAllQuery())
            .postFilter(QueryBuilders.termQuery("f", "v"))
            .aggregation(
                AggregationBuilders
                    .terms("t")
                    .field("f")
                    .subAggregation(AggregationBuilders.avg("a").field("n"))
                    .subAggregation(AggregationBuilders.filter("only", QueryBuilders.termQuery("g", "x")))
            )
            .aggregation(
                AggregationBuilders
                    .dateHistogram("d")
                    .field("ts")
                    .calendarInterval(org.opensearch.search.aggregations.bucket.histogram.DateHistogramInterval.DAY)
            )
            .aggregation(AggregationBuilders.filters("fs", QueryBuilders.termQuery("a", "1"), QueryBuilders.termQuery("b", "2")));
        assertTrue(refusedWithAggregations(source).isEmpty());
    }

    /** A post filter and the filter of an aggregation are checked like the query, at any depth. */
    @Test
    public void testFiltersInEveryQueryBearingPartAreChecked() {
        Map<String, SearchSourceBuilder> refused = new java.util.LinkedHashMap<>();
        refused.put("post_filter", new SearchSourceBuilder().postFilter(lookup()));
        refused.put("filter", new SearchSourceBuilder().aggregation(AggregationBuilders.filter("f", lookup())));
        refused
            .put(
                "filters",
                new SearchSourceBuilder().aggregation(AggregationBuilders.filters("fs", QueryBuilders.matchAllQuery(), lookup()))
            );
        refused
            .put(
                "sub filter",
                new SearchSourceBuilder()
                    .aggregation(
                        AggregationBuilders
                            .terms("t")
                            .field("f")
                            .subAggregation(AggregationBuilders.filter("f", QueryBuilders.boolQuery().must(lookup())))
                    )
            );
        refused
            .forEach((part, source) -> assertEquals("terms query with a lookup", refusedWithAggregations(source).orElse("accepted"), part));
    }

    /** Aggregation types outside the list, scripts and pipeline aggregations are refused, also as sub-aggregations. */
    @Test
    public void testOtherAggregationPartsAreRefused() {
        assertEquals(
            "aggregation [top_hits]",
            refusedWithAggregations(new SearchSourceBuilder().aggregation(AggregationBuilders.topHits("h"))).orElseThrow()
        );
        assertEquals(
            "aggregation [significant_terms]",
            refusedWithAggregations(
                new SearchSourceBuilder()
                    .aggregation(
                        AggregationBuilders.terms("t").field("f").subAggregation(AggregationBuilders.significantTerms("s").field("g"))
                    )
            ).orElseThrow()
        );
        assertEquals(
            "script in aggregation [t]",
            refusedWithAggregations(new SearchSourceBuilder().aggregation(AggregationBuilders.terms("t").script(new Script("'x'"))))
                .orElseThrow()
        );
        assertEquals(
            "pipeline aggregation [m]",
            refusedWithAggregations(
                new SearchSourceBuilder()
                    .aggregation(AggregationBuilders.terms("t").field("f"))
                    .aggregation(org.opensearch.search.aggregations.PipelineAggregatorBuilders.maxBucket("m", "t>_count"))
            ).orElseThrow()
        );
        assertEquals(
            "pipeline aggregation [m]",
            refusedWithAggregations(
                new SearchSourceBuilder()
                    .aggregation(
                        AggregationBuilders
                            .terms("t")
                            .field("f")
                            .subAggregation(org.opensearch.search.aggregations.PipelineAggregatorBuilders.maxBucket("m", "x>_count"))
                    )
            ).orElseThrow()
        );
        org.opensearch.search.aggregations.bucket.terms.TermsAggregationBuilder subclass =
            new org.opensearch.search.aggregations.bucket.terms.TermsAggregationBuilder("t") {
            };
        assertTrue(refusedWithAggregations(new SearchSourceBuilder().aggregation(subclass.field("f"))).isPresent());
    }

    /** A plugin can accept more_like_this and geo_shape, and then only the forms that read no other document pass. */
    @Test
    public void testAddedQueryTypesStillRefuseTheFormsThatReadOtherDocuments() {
        Set<Class<? extends QueryBuilder>> leaves = new HashSet<>(SearchSourceCheck.DEFAULT_LEAF_QUERIES);
        leaves.add(MoreLikeThisQueryBuilder.class);
        leaves.add(GeoShapeQueryBuilder.class);
        SearchSourceCheck check = SearchSourceCheck.of(SearchSourceCheck.DEFAULT_SOURCE_KEYS, leaves, Set.of());
        assertTrue(check.refusedPart(query(new MoreLikeThisQueryBuilder(new String[] { "f" }, new String[] { "text" }, null))).isEmpty());
        MoreLikeThisQueryBuilder.Item item = new MoreLikeThisQueryBuilder.Item("other", "1");
        assertEquals(
            "more_like_this query with documents",
            check
                .refusedPart(query(new MoreLikeThisQueryBuilder(new String[] { "f" }, null, new MoreLikeThisQueryBuilder.Item[] { item })))
                .orElseThrow()
        );
        assertEquals(
            "more_like_this query with documents",
            check
                .refusedPart(
                    query(
                        new MoreLikeThisQueryBuilder(new String[] { "f" }, new String[] { "text" }, null)
                            .unlike(new MoreLikeThisQueryBuilder.Item[] { item })
                    )
                )
                .orElseThrow()
        );
        assertTrue(check.refusedPart(query(new GeoShapeQueryBuilder("loc", new org.opensearch.geometry.Point(0, 0)))).isEmpty());
        assertEquals(
            "geo_shape query with an indexed shape",
            check.refusedPart(query(new GeoShapeQueryBuilder("loc", "shape-id").indexedShapeIndex("shapes"))).orElseThrow()
        );
    }

    /** wrapper, template and percolate are refused even when a check lists them, and so is an inline search pipeline. */
    @Test
    public void testSomePartsAreRefusedInEveryCheck() {
        Set<Class<? extends QueryBuilder>> leaves = new HashSet<>(SearchSourceCheck.DEFAULT_LEAF_QUERIES);
        leaves.add(WrapperQueryBuilder.class);
        leaves.add(org.opensearch.index.query.TemplateQueryBuilder.class);
        SearchSourceCheck check = SearchSourceCheck.of(SearchSourceCheck.DEFAULT_SOURCE_KEYS, leaves, Set.of());
        assertEquals("query [wrapper]", check.refusedPart(query(new WrapperQueryBuilder("{\"match_all\":{}}"))).orElseThrow());
        assertEquals(
            "query [template]",
            check.refusedPart(query(new org.opensearch.index.query.TemplateQueryBuilder(Map.of("match_all", Map.of())))).orElseThrow()
        );
        Set<String> keys = new HashSet<>(SearchSourceCheck.DEFAULT_SOURCE_KEYS);
        keys.add("search_pipeline");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SearchSourceCheck.of(keys, leaves, Set.of()));
        assertEquals("The source key [search_pipeline] cannot be accepted.", e.getMessage());
    }

    /** The accepted keys are listed in order, for an error message. */
    @Test
    public void testTheAcceptedKeysAreListedInOrder() {
        assertEquals("_source, from, query, size, sort, timeout, track_total_hits", SearchSourceCheck.defaults().acceptedKeysText());
    }

    /**
     * Pins the keys that the search source declares. The check reads the serialized source, so an option added by a
     * core upgrade fails here and is reviewed for whether {@code toXContent} writes it.
     */
    @Test
    public void testTheSourceKeysAreTheReviewedOnes() throws IllegalAccessException {
        java.util.Set<String> keys = new java.util.TreeSet<>();
        for (java.lang.reflect.Field field : SearchSourceBuilder.class.getFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) && field.getType() == ParseField.class) {
                keys.add(((ParseField) field.get(null)).getPreferredName());
            }
        }
        assertEquals(
            new java.util.TreeSet<>(
                java.util.List
                    .of(
                        "_source",
                        "aggregations",
                        "aggs",
                        "collapse",
                        "derived",
                        "docvalue_fields",
                        "explain",
                        "ext",
                        "fields",
                        "from",
                        "highlight",
                        "ignore_failure",
                        "include_named_queries_score",
                        "indices_boost",
                        "min_score",
                        "pit",
                        "post_filter",
                        "profile",
                        "query",
                        "rescore",
                        "script",
                        "script_fields",
                        "search_after",
                        "search_pipeline",
                        "seq_no_primary_term",
                        "size",
                        "slice",
                        "sort",
                        "stats",
                        "stored_fields",
                        "suggest",
                        "terminate_after",
                        "timeout",
                        "track_scores",
                        "track_total_hits",
                        "verbose_pipeline",
                        "version"
                    )
            ),
            keys
        );
    }

    private static SearchSourceBuilder parse(String json) throws java.io.IOException {
        org.opensearch.core.xcontent.NamedXContentRegistry registry = new org.opensearch.core.xcontent.NamedXContentRegistry(
            new org.opensearch.search.SearchModule(org.opensearch.common.settings.Settings.EMPTY, java.util.List.of()).getNamedXContents()
        );
        try (
            org.opensearch.core.xcontent.XContentParser parser = org.opensearch.common.xcontent.json.JsonXContent.jsonXContent
                .createParser(registry, org.opensearch.core.xcontent.DeprecationHandler.THROW_UNSUPPORTED_OPERATION, json)
        ) {
            return SearchSourceBuilder.fromXContent(parser);
        }
    }

    /** A minimal search extension, standing in for one a plugin registers. */
    private static final class TestExt extends org.opensearch.search.SearchExtBuilder {
        @Override
        public String getWriteableName() {
            return "test_ext";
        }

        @Override
        public void writeTo(org.opensearch.core.common.io.stream.StreamOutput out) {}

        @Override
        public org.opensearch.core.xcontent.XContentBuilder toXContent(
            org.opensearch.core.xcontent.XContentBuilder builder,
            org.opensearch.core.xcontent.ToXContent.Params params
        ) throws java.io.IOException {
            return builder.field("test_ext", true);
        }

        @Override
        public int hashCode() {
            return 1;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof TestExt;
        }
    }
}
