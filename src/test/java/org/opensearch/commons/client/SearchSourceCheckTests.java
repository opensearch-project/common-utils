/*
 * Copyright OpenSearch Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.opensearch.commons.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.apache.lucene.search.Query;
import org.apache.lucene.search.join.ScoreMode;
import org.junit.jupiter.api.Test;
import org.opensearch.common.settings.Settings;
import org.opensearch.common.unit.TimeValue;
import org.opensearch.common.xcontent.json.JsonXContent;
import org.opensearch.core.ParseField;
import org.opensearch.core.common.io.stream.StreamOutput;
import org.opensearch.core.xcontent.DeprecationHandler;
import org.opensearch.core.xcontent.NamedXContentRegistry;
import org.opensearch.core.xcontent.ToXContent;
import org.opensearch.core.xcontent.XContentBuilder;
import org.opensearch.core.xcontent.XContentParser;
import org.opensearch.geometry.Point;
import org.opensearch.index.query.AbstractQueryBuilder;
import org.opensearch.index.query.BoolQueryBuilder;
import org.opensearch.index.query.BoostingQueryBuilder;
import org.opensearch.index.query.ConstantScoreQueryBuilder;
import org.opensearch.index.query.DisMaxQueryBuilder;
import org.opensearch.index.query.ExistsQueryBuilder;
import org.opensearch.index.query.FieldMaskingSpanQueryBuilder;
import org.opensearch.index.query.GeoShapeQueryBuilder;
import org.opensearch.index.query.IdsQueryBuilder;
import org.opensearch.index.query.MatchAllQueryBuilder;
import org.opensearch.index.query.MatchNoneQueryBuilder;
import org.opensearch.index.query.MatchPhrasePrefixQueryBuilder;
import org.opensearch.index.query.MatchPhraseQueryBuilder;
import org.opensearch.index.query.MatchQueryBuilder;
import org.opensearch.index.query.MoreLikeThisQueryBuilder;
import org.opensearch.index.query.MultiMatchQueryBuilder;
import org.opensearch.index.query.NestedQueryBuilder;
import org.opensearch.index.query.PrefixQueryBuilder;
import org.opensearch.index.query.QueryBuilder;
import org.opensearch.index.query.QueryBuilders;
import org.opensearch.index.query.QueryShardContext;
import org.opensearch.index.query.QueryStringQueryBuilder;
import org.opensearch.index.query.RangeQueryBuilder;
import org.opensearch.index.query.SimpleQueryStringBuilder;
import org.opensearch.index.query.SpanContainingQueryBuilder;
import org.opensearch.index.query.SpanFirstQueryBuilder;
import org.opensearch.index.query.SpanMultiTermQueryBuilder;
import org.opensearch.index.query.SpanNearQueryBuilder;
import org.opensearch.index.query.SpanNotQueryBuilder;
import org.opensearch.index.query.SpanOrQueryBuilder;
import org.opensearch.index.query.SpanWithinQueryBuilder;
import org.opensearch.index.query.TemplateQueryBuilder;
import org.opensearch.index.query.TermQueryBuilder;
import org.opensearch.index.query.TermsQueryBuilder;
import org.opensearch.index.query.WildcardQueryBuilder;
import org.opensearch.index.query.WrapperQueryBuilder;
import org.opensearch.index.query.functionscore.FunctionScoreQueryBuilder;
import org.opensearch.index.query.functionscore.ScriptScoreQueryBuilder;
import org.opensearch.indices.TermsLookup;
import org.opensearch.script.Script;
import org.opensearch.search.SearchExtBuilder;
import org.opensearch.search.SearchModule;
import org.opensearch.search.aggregations.AggregationBuilder;
import org.opensearch.search.aggregations.AggregationBuilders;
import org.opensearch.search.aggregations.PipelineAggregatorBuilders;
import org.opensearch.search.aggregations.bucket.adjacency.AdjacencyMatrixAggregationBuilder;
import org.opensearch.search.aggregations.bucket.filter.FilterAggregationBuilder;
import org.opensearch.search.aggregations.bucket.filter.FiltersAggregationBuilder;
import org.opensearch.search.aggregations.bucket.histogram.DateHistogramAggregationBuilder;
import org.opensearch.search.aggregations.bucket.histogram.DateHistogramInterval;
import org.opensearch.search.aggregations.bucket.histogram.HistogramAggregationBuilder;
import org.opensearch.search.aggregations.bucket.terms.SignificantTermsAggregationBuilder;
import org.opensearch.search.aggregations.bucket.terms.TermsAggregationBuilder;
import org.opensearch.search.aggregations.metrics.AvgAggregationBuilder;
import org.opensearch.search.aggregations.metrics.CardinalityAggregationBuilder;
import org.opensearch.search.aggregations.metrics.MaxAggregationBuilder;
import org.opensearch.search.aggregations.metrics.MinAggregationBuilder;
import org.opensearch.search.aggregations.metrics.ScriptedMetricAggregationBuilder;
import org.opensearch.search.aggregations.metrics.StatsAggregationBuilder;
import org.opensearch.search.aggregations.metrics.SumAggregationBuilder;
import org.opensearch.search.aggregations.metrics.TopHitsAggregationBuilder;
import org.opensearch.search.aggregations.metrics.ValueCountAggregationBuilder;
import org.opensearch.search.builder.PointInTimeBuilder;
import org.opensearch.search.builder.SearchSourceBuilder;
import org.opensearch.search.collapse.CollapseBuilder;
import org.opensearch.search.fetch.subphase.highlight.HighlightBuilder;
import org.opensearch.search.rescore.QueryRescorerBuilder;
import org.opensearch.search.slice.SliceBuilder;
import org.opensearch.search.sort.NestedSortBuilder;
import org.opensearch.search.sort.ScriptSortBuilder;
import org.opensearch.search.sort.SortBuilders;
import org.opensearch.search.sort.SortOrder;
import org.opensearch.search.suggest.SuggestBuilder;
import org.opensearch.search.suggest.SuggestBuilders;

/** Tests the checks that {@link SearchSourceCheck} applies to a search source that a user supplies. */
public class SearchSourceCheckTests {

    private static final String LOOKUP = "terms query with a lookup";

    private static Optional<String> refusedPart(SearchSourceBuilder source) {
        return SearchSourceCheck.defaults().refusedPart(source);
    }

    private static SearchSourceCheck withAggregations() {
        Set<String> keys = new HashSet<>(SearchSourceCheck.DEFAULT_SOURCE_KEYS);
        keys.add("aggregations");
        keys.add("post_filter");
        return SearchSourceCheck.of(keys, SearchSourceCheck.DEFAULT_LEAF_QUERIES, SearchSourceCheck.DEFAULT_AGGREGATIONS);
    }

    private static String refusedWithAggregations(SearchSourceBuilder source) {
        return withAggregations().refusedPart(source).orElse("accepted");
    }

    private static String refused(SearchSourceBuilder source) {
        return refusedPart(source).orElse("accepted");
    }

    private static TermsQueryBuilder lookup() {
        return new TermsQueryBuilder("name", new TermsLookup("other", "1", "vals"));
    }

    private static SearchSourceBuilder query(QueryBuilder query) {
        return new SearchSourceBuilder().query(query);
    }

    private static SearchSourceBuilder parse(String json) throws IOException {
        NamedXContentRegistry registry = new NamedXContentRegistry(new SearchModule(Settings.EMPTY, List.of()).getNamedXContents());
        try (XContentParser parser = JsonXContent.jsonXContent.createParser(registry, DeprecationHandler.IGNORE_DEPRECATIONS, json)) {
            return SearchSourceBuilder.fromXContent(parser);
        }
    }

    @Test
    public void testAnEmptySourceIsAccepted() {
        assertEquals(Optional.empty(), refusedPart(null));
        assertEquals(Optional.empty(), refusedPart(new SearchSourceBuilder()));
    }

    @Test
    public void testATypicalSearchIsAccepted() {
        SearchSourceBuilder source = new SearchSourceBuilder()
            .query(QueryBuilders.boolQuery().must(QueryBuilders.termQuery("type", "A")).must(QueryBuilders.termQuery("status", "B")))
            .from(10)
            .size(10)
            .sort(SortBuilders.fieldSort("timestamp").order(SortOrder.DESC))
            .sort(SortBuilders.scoreSort())
            .fetchSource(null, new String[] { "results" })
            .trackTotalHitsUpTo(1000)
            .timeout(TimeValue.timeValueSeconds(5));
        assertEquals("accepted", refused(source));
    }

    @Test
    public void testEachAcceptedQueryTypeIsAcceptedInEveryWalkedCompound() {
        QueryBuilder[] accepted = {
            QueryBuilders.matchAllQuery(),
            new MatchNoneQueryBuilder(),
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
            assertEquals("accepted", refused(query(query)), query.getName());
            assertEquals("accepted", refused(query(QueryBuilders.boolQuery().filter(query))), query.getName());
            assertEquals("accepted", refused(query(new ConstantScoreQueryBuilder(query))), query.getName());
            assertEquals("accepted", refused(query(new DisMaxQueryBuilder().add(query))), query.getName());
            assertEquals("accepted", refused(query(QueryBuilders.boostingQuery(query, query))), query.getName());
        }
    }

    @Test
    public void testATermsLookupIsRefusedInEveryWalkedCompound() {
        QueryBuilder[] queries = {
            lookup(),
            QueryBuilders.boolQuery().must(lookup()),
            QueryBuilders.boolQuery().should(lookup()),
            QueryBuilders.boolQuery().mustNot(lookup()),
            QueryBuilders.boolQuery().filter(lookup()),
            QueryBuilders.boolQuery().filter(QueryBuilders.boolQuery().must(QueryBuilders.matchAllQuery()).should(lookup())),
            new ConstantScoreQueryBuilder(lookup()),
            new DisMaxQueryBuilder().add(QueryBuilders.matchAllQuery()).add(lookup()),
            QueryBuilders.boostingQuery(lookup(), QueryBuilders.matchAllQuery()),
            QueryBuilders.boostingQuery(QueryBuilders.matchAllQuery(), lookup()) };
        for (QueryBuilder query : queries) {
            assertEquals(LOOKUP, refused(query(query)), query.toString());
        }
    }

    @Test
    public void testOtherQueryTypesAreRefusedByName() {
        QueryBuilder[] queries = {
            new MoreLikeThisQueryBuilder(new String[] { "f" }, new String[] { "text" }, null),
            new WrapperQueryBuilder("{\"match_all\":{}}"),
            new TemplateQueryBuilder(Map.of("match_all", Map.of())),
            QueryBuilders.nestedQuery("p", QueryBuilders.matchAllQuery(), ScoreMode.None),
            QueryBuilders.functionScoreQuery(QueryBuilders.matchAllQuery()),
            QueryBuilders.scriptQuery(new Script("true")),
            QueryBuilders.fuzzyQuery("f", "v"),
            QueryBuilders.regexpQuery("f", "v.*") };
        for (QueryBuilder query : queries) {
            assertEquals("query [" + query.getName() + "]", refused(query(query)));
            assertEquals("query [" + query.getName() + "]", refused(query(QueryBuilders.boolQuery().must(query))));
        }
    }

    @Test
    public void testASubclassOfAnAcceptedQueryIsRefused() {
        TermQueryBuilder subclass = new TermQueryBuilder("f", "v") {
        };
        assertEquals("query [term]", refused(query(subclass)));
    }

    @Test
    public void testSourceFieldsOutsideTheDefaultsAreRefused() {
        Map<String, SearchSourceBuilder> refused = new LinkedHashMap<>();
        refused.put("post_filter", new SearchSourceBuilder().postFilter(QueryBuilders.matchAllQuery()));
        refused.put("aggregations", new SearchSourceBuilder().aggregation(AggregationBuilders.terms("t").field("f")));
        refused.put("rescore", new SearchSourceBuilder().addRescorer(new QueryRescorerBuilder(QueryBuilders.matchAllQuery())));
        refused
            .put(
                "suggest",
                new SearchSourceBuilder().suggest(new SuggestBuilder().addSuggestion("s", SuggestBuilders.termSuggestion("f").text("v")))
            );
        refused.put("highlight", new SearchSourceBuilder().highlighter(new HighlightBuilder().field("f")));
        refused.put("collapse", new SearchSourceBuilder().collapse(new CollapseBuilder("f")));
        refused.put("script_fields", new SearchSourceBuilder().scriptField("s", new Script("1")));
        refused.put("search_pipeline", new SearchSourceBuilder().pipeline("my-pipeline"));
        refused.put("min_score", new SearchSourceBuilder().minScore(1f));
        refused.put("explain", new SearchSourceBuilder().explain(true));
        refused.put("stored_fields", new SearchSourceBuilder().storedField("f"));
        refused.put("docvalue_fields", new SearchSourceBuilder().docValueField("f"));
        refused.put("indices_boost", new SearchSourceBuilder().indexBoost("i", 2f));
        refused.put("search_after", new SearchSourceBuilder().searchAfter(new Object[] { 1 }));
        refused.put("terminate_after", new SearchSourceBuilder().terminateAfter(5));
        refused.put("profile", new SearchSourceBuilder().profile(true));
        refused.put("pit", new SearchSourceBuilder().pointInTimeBuilder(new PointInTimeBuilder("id")));
        refused.put("slice", new SearchSourceBuilder().slice(new SliceBuilder(0, 2)));
        refused.put("ext", new SearchSourceBuilder().ext(List.of(new TestExt(false))));
        refused.put("derived", new SearchSourceBuilder().derivedField("d", "keyword", new Script("emit('x')")));
        refused.put("version", new SearchSourceBuilder().version(true));
        refused.put("seq_no_primary_term", new SearchSourceBuilder().seqNoAndPrimaryTerm(true));
        refused.put("track_scores", new SearchSourceBuilder().trackScores(true));
        refused.put("stats", new SearchSourceBuilder().stats(List.of("group")));
        refused.put("include_named_queries_score", new SearchSourceBuilder().includeNamedQueriesScores(true));
        refused.put("verbose_pipeline", new SearchSourceBuilder().verbosePipeline(true));
        refused.forEach((field, source) -> assertEquals("source field [" + field + "]", refused(source), field));
    }

    @Test
    public void testAnInlineSearchPipelineIsRefused() {
        SearchSourceBuilder source = new SearchSourceBuilder()
            .searchPipelineSource(
                Map.of("request_processors", List.of(Map.of("filter_query", Map.of("query", Map.of("match_all", Map.of())))))
            );
        assertEquals("source field [search_pipeline]", refused(source));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testOnlyPlainFieldAndScoreSortsAreAccepted() {
        Map<String, SearchSourceBuilder> refused = new LinkedHashMap<>();
        refused
            .put(
                "sort [_script]",
                new SearchSourceBuilder().sort(SortBuilders.scriptSort(new Script("1"), ScriptSortBuilder.ScriptSortType.NUMBER))
            );
        refused.put("sort [_geo_distance]", new SearchSourceBuilder().sort(SortBuilders.geoDistanceSort("loc", 0, 0)));
        refused
            .put(
                "nested sort with a filter",
                new SearchSourceBuilder().sort(SortBuilders.fieldSort("f").setNestedSort(new NestedSortBuilder("p").setFilter(lookup())))
            );
        refused.put("nested sort", new SearchSourceBuilder().sort(SortBuilders.fieldSort("f").setNestedSort(new NestedSortBuilder("p"))));
        refused.put("deprecated nested path", new SearchSourceBuilder().sort(SortBuilders.fieldSort("f").setNestedPath("p")));
        refused.put("deprecated nested filter", new SearchSourceBuilder().sort(SortBuilders.fieldSort("f").setNestedFilter(lookup())));
        refused
            .put(
                "after an accepted sort",
                new SearchSourceBuilder()
                    .sort(SortBuilders.fieldSort("f"))
                    .sort(SortBuilders.scriptSort(new Script("1"), ScriptSortBuilder.ScriptSortType.NUMBER))
            );
        refused.forEach((name, source) -> assertTrue(refused(source).startsWith("sort ["), name + ": " + refused(source)));
        assertEquals("sort [_script]", refused(refused.get("after an accepted sort")));
        assertEquals("sort [field_sort]", refused(refused.get("deprecated nested filter")));
    }

    @Test
    public void testEmptyPartsOfAParsedSourceAreAccepted() throws IOException {
        for (String json : new String[] { "{\"sort\":[]}", "{\"aggs\":{}}", "{\"ext\":{}}" }) {
            assertEquals("accepted", refused(parse(json)), json);
        }
        assertEquals("source field [aggregations]", refused(parse("{\"aggs\":{\"t\":{\"terms\":{\"field\":\"f\"}}}}")));
    }

    @Test
    public void testParsedSourcesAreRefused() throws IOException {
        String lookupJson = "{\"terms\":{\"f\":{\"index\":\"other\",\"id\":\"1\",\"path\":\"p\"}}}";
        Map<String, String> byDefault = new LinkedHashMap<>();
        byDefault.put("{\"search_pipeline\":\"p\"}", "source field [search_pipeline]");
        byDefault.put("{\"search_pipeline\":{\"request_processors\":[]}}", "source field [search_pipeline]");
        byDefault
            .put(
                "{\"query\":{\"boosting\":{\"positive\":{\"match_all\":{}},\"negative\":" + lookupJson + ",\"negative_boost\":0.5}}}",
                LOOKUP
            );
        byDefault.put("{\"sort\":[{\"_script\":{\"type\":\"number\",\"script\":\"1\"}}]}", "sort [_script]");
        byDefault.put("{\"sort\":[{\"f\":{\"nested_path\":\"p\",\"nested_filter\":" + lookupJson + "}}]}", "sort [field_sort]");
        byDefault.put("{\"sort\":[{\"f\":{\"nested_path\":\"p\"}}]}", "sort [field_sort]");
        for (Map.Entry<String, String> entry : byDefault.entrySet()) {
            assertEquals(entry.getValue(), refused(parse(entry.getKey())), entry.getKey());
        }
        Map<String, String> withAggregations = new LinkedHashMap<>();
        withAggregations.put("{\"aggs\":{\"fs\":{\"filters\":{\"filters\":{\"a\":" + lookupJson + "}}}}}", LOOKUP);
        withAggregations
            .put(
                "{\"aggs\":{\"t\":{\"terms\":{\"field\":\"f\"},\"aggs\":{\"m\":{\"max_bucket\":{\"buckets_path\":\"x>_count\"}}}}}}",
                "pipeline aggregation [max_bucket]"
            );
        withAggregations.put("{\"aggs\":{\"t\":{\"terms\":{\"script\":\"'x'\"}}}}", "script in aggregation [terms]");
        for (Map.Entry<String, String> entry : withAggregations.entrySet()) {
            assertEquals(entry.getValue(), refusedWithAggregations(parse(entry.getKey())), entry.getKey());
        }
    }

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
            .aggregation(AggregationBuilders.dateHistogram("d").field("ts").calendarInterval(DateHistogramInterval.DAY))
            .aggregation(AggregationBuilders.filters("fs", QueryBuilders.termQuery("a", "1"), QueryBuilders.termQuery("b", "2")));
        assertEquals("accepted", refusedWithAggregations(source));
    }

    @Test
    public void testFiltersInEveryQueryBearingPartAreChecked() {
        Map<String, SearchSourceBuilder> refused = new LinkedHashMap<>();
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
        refused.forEach((part, source) -> assertEquals(LOOKUP, refusedWithAggregations(source), part));
    }

    @Test
    public void testOtherAggregationPartsAreRefusedByType() {
        assertEquals(
            "aggregation [top_hits]",
            refusedWithAggregations(new SearchSourceBuilder().aggregation(AggregationBuilders.topHits("h")))
        );
        assertEquals(
            "aggregation [significant_terms]",
            refusedWithAggregations(
                new SearchSourceBuilder()
                    .aggregation(
                        AggregationBuilders.terms("t").field("f").subAggregation(AggregationBuilders.significantTerms("s").field("g"))
                    )
            )
        );
        assertEquals(
            "script in aggregation [terms]",
            refusedWithAggregations(
                new SearchSourceBuilder().aggregation(AggregationBuilders.terms("chosen-name").script(new Script("'x'")))
            )
        );
        assertEquals(
            "pipeline aggregation [max_bucket]",
            refusedWithAggregations(
                new SearchSourceBuilder()
                    .aggregation(AggregationBuilders.terms("t").field("f"))
                    .aggregation(PipelineAggregatorBuilders.maxBucket("chosen-name", "t>_count"))
            )
        );
        assertEquals(
            "aggregation [top_hits]",
            refusedWithAggregations(
                new SearchSourceBuilder()
                    .aggregation(AggregationBuilders.terms("t").field("f"))
                    .aggregation(AggregationBuilders.topHits("h"))
            )
        );
        TermsAggregationBuilder subclass = new TermsAggregationBuilder("t") {
        };
        assertEquals("aggregation [terms]", refusedWithAggregations(new SearchSourceBuilder().aggregation(subclass.field("f"))));
    }

    @Test
    public void testSubAggregationsOfFilterAggregationsAreWalked() {
        List<AggregationBuilder> parents = List
            .of(
                AggregationBuilders.filter("f", QueryBuilders.matchAllQuery()),
                AggregationBuilders.filters("fs", QueryBuilders.matchAllQuery(), QueryBuilders.termQuery("a", "1"))
            );
        for (AggregationBuilder parent : parents) {
            assertEquals(
                "aggregation [top_hits]",
                refusedWithAggregations(
                    new SearchSourceBuilder().aggregation(copy(parent).subAggregation(AggregationBuilders.topHits("h")))
                ),
                parent.getType()
            );
            assertEquals(
                "script in aggregation [terms]",
                refusedWithAggregations(
                    new SearchSourceBuilder()
                        .aggregation(copy(parent).subAggregation(AggregationBuilders.terms("t").script(new Script("'x'"))))
                ),
                parent.getType()
            );
            assertEquals(
                "pipeline aggregation [max_bucket]",
                refusedWithAggregations(
                    new SearchSourceBuilder()
                        .aggregation(copy(parent).subAggregation(PipelineAggregatorBuilders.maxBucket("m", "x>_count")))
                ),
                parent.getType()
            );
        }
    }

    private static AggregationBuilder copy(AggregationBuilder parent) {
        if (parent instanceof FilterAggregationBuilder) {
            return AggregationBuilders.filter("f", QueryBuilders.matchAllQuery());
        }
        return AggregationBuilders.filters("fs", QueryBuilders.matchAllQuery(), QueryBuilders.termQuery("a", "1"));
    }

    @Test
    public void testAddedQueryTypesStillRefuseTheFormsThatReadOtherDocuments() {
        Set<Class<? extends QueryBuilder>> leaves = new HashSet<>(SearchSourceCheck.DEFAULT_LEAF_QUERIES);
        leaves.add(MoreLikeThisQueryBuilder.class);
        leaves.add(GeoShapeQueryBuilder.class);
        SearchSourceCheck check = SearchSourceCheck.of(SearchSourceCheck.DEFAULT_SOURCE_KEYS, leaves, Set.of());
        MoreLikeThisQueryBuilder.Item item = new MoreLikeThisQueryBuilder.Item("other", "1");
        assertEquals(
            Optional.empty(),
            check.refusedPart(query(new MoreLikeThisQueryBuilder(new String[] { "f" }, new String[] { "text" }, null)))
        );
        assertEquals(
            Optional.of("more_like_this query with documents"),
            check.refusedPart(query(new MoreLikeThisQueryBuilder(new String[] { "f" }, null, new MoreLikeThisQueryBuilder.Item[] { item })))
        );
        assertEquals(
            Optional.of("more_like_this query with documents"),
            check
                .refusedPart(
                    query(
                        new MoreLikeThisQueryBuilder(new String[] { "f" }, new String[] { "text" }, null)
                            .unlike(new MoreLikeThisQueryBuilder.Item[] { item })
                    )
                )
        );
        assertEquals(Optional.empty(), check.refusedPart(query(new GeoShapeQueryBuilder("loc", new Point(0, 0)))));
        assertEquals(
            Optional.of("geo_shape query with an indexed shape"),
            check.refusedPart(query(new GeoShapeQueryBuilder("loc", "shape-id").indexedShapeIndex("shapes")))
        );
    }

    @Test
    public void testPercolateIsRefusedEvenWhenListed() {
        SearchSourceCheck check = SearchSourceCheck.of(SearchSourceCheck.DEFAULT_SOURCE_KEYS, Set.of(PercolateStub.class), Set.of());
        assertEquals(Optional.of("query [percolate]"), check.refusedPart(query(new PercolateStub())));
    }

    @Test
    public void testOfRefusesKeysThatTheCheckDoesNotRead() {
        for (String key : List
            .of(
                "rescore",
                "highlight",
                "collapse",
                "suggest",
                "script_fields",
                "derived",
                "ext",
                "pit",
                "search_pipeline",
                "include_named_queries_score",
                "verbose_pipeline"
            )) {
            IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> SearchSourceCheck.of(Set.of(key), Set.of(), Set.of())
            );
            assertEquals("The source key [" + key + "] cannot be accepted, because the check does not read it.", e.getMessage());
        }
        IllegalArgumentException aggs = assertThrows(
            IllegalArgumentException.class,
            () -> SearchSourceCheck.of(Set.of("aggs"), Set.of(), Set.of())
        );
        assertEquals("The source writes [aggs] as [aggregations]; accept [aggregations] instead.", aggs.getMessage());
        Set<String> all = new HashSet<>(SearchSourceCheck.WALKED_KEYS);
        all.addAll(SearchSourceCheck.INERT_KEYS);
        assertDoesNotThrow(() -> SearchSourceCheck.of(all, Set.of(), Set.of()));
    }

    @Test
    public void testOfRefusesQueryTypesThatHoldInnerQueries() {
        List<Class<? extends QueryBuilder>> holders = List
            .of(
                NestedQueryBuilder.class,
                FunctionScoreQueryBuilder.class,
                ScriptScoreQueryBuilder.class,
                SpanNearQueryBuilder.class,
                SpanOrQueryBuilder.class,
                SpanNotQueryBuilder.class,
                SpanFirstQueryBuilder.class,
                SpanContainingQueryBuilder.class,
                SpanWithinQueryBuilder.class,
                FieldMaskingSpanQueryBuilder.class,
                SpanMultiTermQueryBuilder.class
            );
        for (Class<? extends QueryBuilder> type : holders) {
            IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> SearchSourceCheck.of(Set.of(), Set.of(type), Set.of())
            );
            assertEquals("The query type [" + type.getName() + "] holds inner queries, so it cannot be a leaf.", e.getMessage());
        }
        for (Class<? extends QueryBuilder> type : List.of(WrapperQueryBuilder.class, TemplateQueryBuilder.class)) {
            IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> SearchSourceCheck.of(Set.of(), Set.of(type), Set.of())
            );
            assertEquals("The query type [" + type.getName() + "] is refused in every check.", e.getMessage());
        }
        assertDoesNotThrow(
            () -> SearchSourceCheck
                .of(
                    Set.of(),
                    Set
                        .of(
                            BoolQueryBuilder.class,
                            ConstantScoreQueryBuilder.class,
                            DisMaxQueryBuilder.class,
                            BoostingQueryBuilder.class,
                            MoreLikeThisQueryBuilder.class,
                            GeoShapeQueryBuilder.class
                        ),
                    Set.of()
                )
        );
    }

    @Test
    public void testOfRefusesAggregationTypesWithPartsThatTheCheckDoesNotRead() {
        for (Class<? extends AggregationBuilder> type : List
            .of(
                TopHitsAggregationBuilder.class,
                AdjacencyMatrixAggregationBuilder.class,
                ScriptedMetricAggregationBuilder.class,
                SignificantTermsAggregationBuilder.class
            )) {
            IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class,
                () -> SearchSourceCheck.of(Set.of(), Set.of(), Set.of(type))
            );
            assertEquals("The aggregation type [" + type.getName() + "] holds parts that the check does not read.", e.getMessage());
        }
    }

    @Test
    public void testTheDefaultsArePinned() {
        assertEquals(
            Set.of("query", "from", "size", "sort", "_source", "track_total_hits", "timeout"),
            SearchSourceCheck.DEFAULT_SOURCE_KEYS
        );
        assertEquals(
            Set
                .of(
                    MatchAllQueryBuilder.class,
                    MatchNoneQueryBuilder.class,
                    MatchQueryBuilder.class,
                    MatchPhraseQueryBuilder.class,
                    MatchPhrasePrefixQueryBuilder.class,
                    MultiMatchQueryBuilder.class,
                    TermQueryBuilder.class,
                    TermsQueryBuilder.class,
                    RangeQueryBuilder.class,
                    ExistsQueryBuilder.class,
                    IdsQueryBuilder.class,
                    PrefixQueryBuilder.class,
                    WildcardQueryBuilder.class,
                    QueryStringQueryBuilder.class,
                    SimpleQueryStringBuilder.class
                ),
            SearchSourceCheck.DEFAULT_LEAF_QUERIES
        );
        assertEquals(
            Set
                .of(
                    TermsAggregationBuilder.class,
                    AvgAggregationBuilder.class,
                    SumAggregationBuilder.class,
                    MinAggregationBuilder.class,
                    MaxAggregationBuilder.class,
                    ValueCountAggregationBuilder.class,
                    CardinalityAggregationBuilder.class,
                    StatsAggregationBuilder.class,
                    DateHistogramAggregationBuilder.class,
                    HistogramAggregationBuilder.class,
                    FilterAggregationBuilder.class,
                    FiltersAggregationBuilder.class
                ),
            SearchSourceCheck.DEFAULT_AGGREGATIONS
        );
    }

    @Test
    public void testOfRejectsNullsAndCopiesItsArguments() {
        assertThrows(NullPointerException.class, () -> SearchSourceCheck.of(null, Set.of(), Set.of()));
        assertThrows(NullPointerException.class, () -> SearchSourceCheck.of(Set.of(), null, Set.of()));
        assertThrows(NullPointerException.class, () -> SearchSourceCheck.of(Set.of(), Set.of(), null));
        Set<String> withNull = new HashSet<>();
        withNull.add(null);
        assertThrows(NullPointerException.class, () -> SearchSourceCheck.of(withNull, Set.of(), Set.of()));
        Set<String> keys = new HashSet<>(Set.of("query"));
        Set<Class<? extends QueryBuilder>> leaves = new HashSet<>(Set.of(MatchAllQueryBuilder.class));
        SearchSourceCheck check = SearchSourceCheck.of(keys, leaves, Set.of());
        keys.add("size");
        leaves.add(TermQueryBuilder.class);
        assertEquals(Optional.of("source field [size]"), check.refusedPart(new SearchSourceBuilder().size(1)));
        assertEquals(Optional.of("query [term]"), check.refusedPart(query(QueryBuilders.termQuery("f", "v"))));
        assertEquals("query", check.acceptedKeysText());
    }

    @Test
    public void testEnsureAcceptedThrowsWithThePartAndTheAcceptedFields() {
        assertDoesNotThrow(() -> SearchSourceCheck.defaults().ensureAccepted(null));
        assertDoesNotThrow(() -> SearchSourceCheck.defaults().ensureAccepted(query(QueryBuilders.matchAllQuery())));
        IllegalArgumentException e = assertThrows(
            IllegalArgumentException.class,
            () -> SearchSourceCheck.defaults().ensureAccepted(query(lookup()))
        );
        assertEquals(
            "The search source part [terms query with a lookup] is not accepted. "
                + "Accepted source fields: _source, from, query, size, sort, timeout, track_total_hits",
            e.getMessage()
        );
    }

    @Test
    public void testASourceThatCannotBeReadBackIsRefused() {
        assertEquals("a source that cannot be read back", refused(new SearchSourceBuilder().ext(List.of(new TestExt(true)))));
    }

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
        Set<String> keys = new TreeSet<>();
        for (Field field : SearchSourceBuilder.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == ParseField.class) {
                keys.add(((ParseField) field.get(null)).getPreferredName());
            }
        }
        assertEquals(
            new TreeSet<>(
                List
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

    /**
     * Pins the instance fields of the search source. A part added by a core upgrade that {@code toXContent} does not
     * write would not reach the check, so a new field fails here and is reviewed.
     */
    @Test
    public void testTheSourceFieldsAreTheReviewedOnes() {
        Set<String> fields = new TreeSet<>();
        for (Field field : SearchSourceBuilder.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) == false) {
                fields.add(field.getName());
            }
        }
        assertEquals(
            new TreeSet<>(
                List
                    .of(
                        "aggregations",
                        "collapse",
                        "derivedFields",
                        "derivedFieldsObject",
                        "docValueFields",
                        "explain",
                        "extBuilders",
                        "fetchFields",
                        "fetchSourceContext",
                        "from",
                        "highlightBuilder",
                        "includeNamedQueriesScore",
                        "indexBoosts",
                        "minScore",
                        "pointInTimeBuilder",
                        "postQueryBuilder",
                        "profile",
                        "queryBuilder",
                        "rescoreBuilders",
                        "scriptFields",
                        "searchAfterBuilder",
                        "searchPipeline",
                        "searchPipelineSource",
                        "seqNoAndPrimaryTerm",
                        "size",
                        "sliceBuilder",
                        "sorts",
                        "stats",
                        "storedFieldsContext",
                        "suggestBuilder",
                        "terminateAfter",
                        "timeout",
                        "trackScores",
                        "trackTotalHitsUpTo",
                        "verbosePipeline",
                        "version"
                    )
            ),
            fields
        );
    }

    /** A query named percolate, standing in for the percolator module's query. */
    private static final class PercolateStub extends AbstractQueryBuilder<PercolateStub> {
        @Override
        public String getWriteableName() {
            return "percolate";
        }

        @Override
        protected void doWriteTo(StreamOutput out) {}

        @Override
        protected void doXContent(XContentBuilder builder, ToXContent.Params params) throws IOException {
            builder.startObject(getWriteableName()).endObject();
        }

        @Override
        protected Query doToQuery(QueryShardContext context) {
            throw new UnsupportedOperationException();
        }

        @Override
        protected boolean doEquals(PercolateStub other) {
            return true;
        }

        @Override
        protected int doHashCode() {
            return 1;
        }
    }

    /** A minimal search extension, standing in for one a plugin registers. */
    private static final class TestExt extends SearchExtBuilder {
        private final boolean failToWrite;

        TestExt(boolean failToWrite) {
            this.failToWrite = failToWrite;
        }

        @Override
        public String getWriteableName() {
            return "test_ext";
        }

        @Override
        public void writeTo(StreamOutput out) {}

        @Override
        public XContentBuilder toXContent(XContentBuilder builder, ToXContent.Params params) throws IOException {
            if (failToWrite) {
                throw new IOException("cannot write");
            }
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
