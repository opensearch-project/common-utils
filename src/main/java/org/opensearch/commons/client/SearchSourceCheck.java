/*
 * Copyright OpenSearch Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.opensearch.commons.client;

import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.opensearch.common.xcontent.XContentFactory;
import org.opensearch.common.xcontent.XContentHelper;
import org.opensearch.core.common.bytes.BytesReference;
import org.opensearch.core.xcontent.MediaTypeRegistry;
import org.opensearch.core.xcontent.ToXContent;
import org.opensearch.core.xcontent.XContentBuilder;
import org.opensearch.index.query.BoolQueryBuilder;
import org.opensearch.index.query.BoostingQueryBuilder;
import org.opensearch.index.query.ConstantScoreQueryBuilder;
import org.opensearch.index.query.DisMaxQueryBuilder;
import org.opensearch.index.query.ExistsQueryBuilder;
import org.opensearch.index.query.GeoShapeQueryBuilder;
import org.opensearch.index.query.IdsQueryBuilder;
import org.opensearch.index.query.MatchAllQueryBuilder;
import org.opensearch.index.query.MatchNoneQueryBuilder;
import org.opensearch.index.query.MatchPhrasePrefixQueryBuilder;
import org.opensearch.index.query.MatchPhraseQueryBuilder;
import org.opensearch.index.query.MatchQueryBuilder;
import org.opensearch.index.query.MoreLikeThisQueryBuilder;
import org.opensearch.index.query.MultiMatchQueryBuilder;
import org.opensearch.index.query.PrefixQueryBuilder;
import org.opensearch.index.query.QueryBuilder;
import org.opensearch.index.query.QueryStringQueryBuilder;
import org.opensearch.index.query.RangeQueryBuilder;
import org.opensearch.index.query.SimpleQueryStringBuilder;
import org.opensearch.index.query.TermQueryBuilder;
import org.opensearch.index.query.TermsQueryBuilder;
import org.opensearch.index.query.WildcardQueryBuilder;
import org.opensearch.search.aggregations.AggregationBuilder;
import org.opensearch.search.aggregations.PipelineAggregationBuilder;
import org.opensearch.search.aggregations.bucket.filter.FilterAggregationBuilder;
import org.opensearch.search.aggregations.bucket.filter.FiltersAggregationBuilder;
import org.opensearch.search.aggregations.bucket.filter.FiltersAggregator;
import org.opensearch.search.aggregations.bucket.histogram.DateHistogramAggregationBuilder;
import org.opensearch.search.aggregations.bucket.histogram.HistogramAggregationBuilder;
import org.opensearch.search.aggregations.bucket.terms.TermsAggregationBuilder;
import org.opensearch.search.aggregations.metrics.AvgAggregationBuilder;
import org.opensearch.search.aggregations.metrics.CardinalityAggregationBuilder;
import org.opensearch.search.aggregations.metrics.MaxAggregationBuilder;
import org.opensearch.search.aggregations.metrics.MinAggregationBuilder;
import org.opensearch.search.aggregations.metrics.StatsAggregationBuilder;
import org.opensearch.search.aggregations.metrics.SumAggregationBuilder;
import org.opensearch.search.aggregations.metrics.ValueCountAggregationBuilder;
import org.opensearch.search.aggregations.support.ValuesSourceAggregationBuilder;
import org.opensearch.search.builder.SearchSourceBuilder;
import org.opensearch.search.sort.FieldSortBuilder;
import org.opensearch.search.sort.ScoreSortBuilder;
import org.opensearch.search.sort.SortBuilder;

/**
 * Checks a search source that a user supplies before it runs on a {@link PluginClient}, and names the first part it
 * refuses so the caller can answer with a 400.
 * <p>
 * A search on the plugin client runs with the plugin's permissions, so the check accepts only reviewed parts: the
 * top-level keys and the query and aggregation types in its allowlists, matched by exact class so a subclass that a
 * plugin registers is refused. Compound queries and sub-aggregations are walked. Parts that read other documents are
 * refused even when their type is accepted: a terms lookup, a {@code more_like_this} query with documents, a
 * {@code geo_shape} query with an indexed shape, scripts in aggregations, script and nested sorts. The query types
 * {@code wrapper}, {@code template} and {@code percolate} and an inline {@code search_pipeline} are always refused.
 */
public final class SearchSourceCheck {

    /** Top-level keys of the default check, as the source writes them. */
    public static final Set<String> DEFAULT_SOURCE_KEYS = Set.of("query", "from", "size", "sort", "_source", "track_total_hits", "timeout");

    /** Queries without children that the default check accepts. */
    public static final Set<Class<? extends QueryBuilder>> DEFAULT_LEAF_QUERIES = Set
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
        );

    /** Aggregations that the check accepts when the {@code aggregations} key is accepted. */
    public static final Set<Class<? extends AggregationBuilder>> DEFAULT_AGGREGATIONS = Set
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
        );

    /** Query types that run another query given as text or that read other documents, refused in every check. */
    private static final Set<String> ALWAYS_REFUSED_QUERIES = Set.of("wrapper", "template", "percolate");

    /** Top-level keys refused in every check. */
    private static final Set<String> ALWAYS_REFUSED_KEYS = Set.of("search_pipeline");

    private static final SearchSourceCheck DEFAULT = new SearchSourceCheck(DEFAULT_SOURCE_KEYS, DEFAULT_LEAF_QUERIES, Set.of());

    private final Set<String> sourceKeys;
    private final Set<Class<? extends QueryBuilder>> leafQueries;
    private final Set<Class<? extends AggregationBuilder>> aggregations;

    private SearchSourceCheck(
        Set<String> sourceKeys,
        Set<Class<? extends QueryBuilder>> leafQueries,
        Set<Class<? extends AggregationBuilder>> aggregations
    ) {
        for (String key : sourceKeys) {
            if (ALWAYS_REFUSED_KEYS.contains(key)) {
                throw new IllegalArgumentException("The source key [" + key + "] cannot be accepted.");
            }
        }
        this.sourceKeys = Set.copyOf(sourceKeys);
        this.leafQueries = Set.copyOf(leafQueries);
        this.aggregations = Set.copyOf(aggregations);
    }

    /**
     * Returns the check with the default allowlists, which accepts no aggregations.
     *
     * @return the default check
     */
    public static SearchSourceCheck defaults() {
        return DEFAULT;
    }

    /**
     * Returns a check with the given allowlists.
     *
     * @param sourceKeys the accepted top-level keys, as the source writes them
     * @param leafQueries the accepted queries without children; compound queries are always walked
     * @param aggregations the accepted aggregations, used only when {@code aggregations} is an accepted key
     * @return the check
     * @throws IllegalArgumentException if a key is one that is refused in every check
     */
    public static SearchSourceCheck of(
        Set<String> sourceKeys,
        Set<Class<? extends QueryBuilder>> leafQueries,
        Set<Class<? extends AggregationBuilder>> aggregations
    ) {
        return new SearchSourceCheck(sourceKeys, leafQueries, aggregations);
    }

    /**
     * Returns the accepted top-level keys as a sorted, comma-separated list, for an error message.
     *
     * @return the accepted keys
     */
    public String acceptedKeysText() {
        return String.join(", ", new TreeSet<>(sourceKeys));
    }

    /**
     * Checks a search source.
     *
     * @param source the search source that the user supplied; null is accepted
     * @return the name of the first refused part, or empty when the whole source is accepted
     */
    public Optional<String> refusedPart(SearchSourceBuilder source) {
        if (source == null) {
            return Optional.empty();
        }
        Optional<String> refused = refusedKey(source);
        if (refused.isEmpty() && source.sorts() != null) {
            refused = source
                .sorts()
                .stream()
                .filter(sort -> isAcceptedSort(sort) == false)
                .findFirst()
                .map(sort -> "sort [" + sort.getWriteableName() + "]");
        }
        if (refused.isEmpty() && source.query() != null) {
            refused = refusedQuery(source.query());
        }
        if (refused.isEmpty() && source.postFilter() != null) {
            refused = refusedQuery(source.postFilter());
        }
        if (refused.isEmpty() && source.aggregations() != null) {
            refused = refusedAggregations(
                source.aggregations().getAggregatorFactories(),
                source.aggregations().getPipelineAggregatorFactories()
            );
        }
        return refused;
    }

    /**
     * Names the first top-level key outside the allowlist. The source is read back from its own XContent, which writes
     * every part that is set, so a key added to the source later is refused until it is reviewed.
     */
    private Optional<String> refusedKey(SearchSourceBuilder source) {
        Map<String, Object> keys;
        try (XContentBuilder builder = XContentFactory.jsonBuilder()) {
            source.toXContent(builder, ToXContent.EMPTY_PARAMS);
            keys = XContentHelper.convertToMap(BytesReference.bytes(builder), false, MediaTypeRegistry.JSON).v2();
        } catch (IOException | RuntimeException e) {
            return Optional.of("a source that cannot be read back");
        }
        return new TreeSet<>(keys.keySet())
            .stream()
            .filter(key -> sourceKeys.contains(key) == false)
            .findFirst()
            .map(key -> "source field [" + key + "]");
    }

    private static boolean isAcceptedSort(SortBuilder<?> sort) {
        if (sort.getClass() == ScoreSortBuilder.class) {
            return true;
        }
        if (sort.getClass() != FieldSortBuilder.class) {
            return false;
        }
        FieldSortBuilder fieldSort = (FieldSortBuilder) sort;
        // A nested sort carries its own filter query.
        @SuppressWarnings("deprecation")
        boolean hasNestedFilter = fieldSort.getNestedFilter() != null || fieldSort.getNestedPath() != null;
        return fieldSort.getNestedSort() == null && hasNestedFilter == false;
    }

    private Optional<String> refusedQuery(QueryBuilder query) {
        if (ALWAYS_REFUSED_QUERIES.contains(query.getName())) {
            return Optional.of("query [" + query.getName() + "]");
        }
        Class<?> type = query.getClass();
        if (type == BoolQueryBuilder.class) {
            BoolQueryBuilder bool = (BoolQueryBuilder) query;
            return firstRefused(List.of(bool.must(), bool.should(), bool.mustNot(), bool.filter()));
        }
        if (type == ConstantScoreQueryBuilder.class) {
            return refusedQuery(((ConstantScoreQueryBuilder) query).innerQuery());
        }
        if (type == DisMaxQueryBuilder.class) {
            return firstRefused(List.of(((DisMaxQueryBuilder) query).innerQueries()));
        }
        if (type == BoostingQueryBuilder.class) {
            BoostingQueryBuilder boosting = (BoostingQueryBuilder) query;
            return firstRefused(List.of(List.of(boosting.positiveQuery(), boosting.negativeQuery())));
        }
        if (leafQueries.contains(type) == false) {
            return Optional.of("query [" + query.getName() + "]");
        }
        if (type == TermsQueryBuilder.class && ((TermsQueryBuilder) query).termsLookup() != null) {
            return Optional.of("terms query with a lookup");
        }
        if (type == MoreLikeThisQueryBuilder.class && ((MoreLikeThisQueryBuilder) query).likeItems().length > 0) {
            return Optional.of("more_like_this query with documents");
        }
        if (type == MoreLikeThisQueryBuilder.class && ((MoreLikeThisQueryBuilder) query).unlikeItems().length > 0) {
            return Optional.of("more_like_this query with documents");
        }
        if (type == GeoShapeQueryBuilder.class && ((GeoShapeQueryBuilder) query).indexedShapeId() != null) {
            return Optional.of("geo_shape query with an indexed shape");
        }
        return Optional.empty();
    }

    private Optional<String> firstRefused(Collection<? extends Collection<QueryBuilder>> clauseLists) {
        for (Collection<QueryBuilder> clauses : clauseLists) {
            for (QueryBuilder clause : clauses) {
                Optional<String> refused = refusedQuery(clause);
                if (refused.isPresent()) {
                    return refused;
                }
            }
        }
        return Optional.empty();
    }

    private Optional<String> refusedAggregations(
        Collection<AggregationBuilder> aggregationBuilders,
        Collection<PipelineAggregationBuilder> pipelines
    ) {
        if (pipelines.isEmpty() == false) {
            return Optional.of("pipeline aggregation [" + pipelines.iterator().next().getName() + "]");
        }
        for (AggregationBuilder aggregation : aggregationBuilders) {
            Optional<String> refused = refusedAggregation(aggregation);
            if (refused.isPresent()) {
                return refused;
            }
        }
        return Optional.empty();
    }

    private Optional<String> refusedAggregation(AggregationBuilder aggregation) {
        if (aggregations.contains(aggregation.getClass()) == false) {
            return Optional.of("aggregation [" + aggregation.getType() + "]");
        }
        if (aggregation instanceof ValuesSourceAggregationBuilder<?> valuesSource && valuesSource.script() != null) {
            return Optional.of("script in aggregation [" + aggregation.getName() + "]");
        }
        if (aggregation instanceof FilterAggregationBuilder filter) {
            Optional<String> refused = refusedQuery(filter.getFilter());
            if (refused.isPresent()) {
                return refused;
            }
        }
        if (aggregation instanceof FiltersAggregationBuilder filters) {
            for (FiltersAggregator.KeyedFilter keyed : filters.filters()) {
                Optional<String> refused = refusedQuery(keyed.filter());
                if (refused.isPresent()) {
                    return refused;
                }
            }
        }
        return refusedAggregations(aggregation.getSubAggregations(), aggregation.getPipelineAggregations());
    }
}
