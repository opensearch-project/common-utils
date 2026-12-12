/*
 * Copyright OpenSearch Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.opensearch.commons.client;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import org.opensearch.index.query.TemplateQueryBuilder;
import org.opensearch.index.query.TermQueryBuilder;
import org.opensearch.index.query.TermsQueryBuilder;
import org.opensearch.index.query.WildcardQueryBuilder;
import org.opensearch.index.query.WrapperQueryBuilder;
import org.opensearch.search.aggregations.AggregationBuilder;
import org.opensearch.search.aggregations.PipelineAggregationBuilder;
import org.opensearch.search.aggregations.bucket.adjacency.AdjacencyMatrixAggregationBuilder;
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
import org.opensearch.search.aggregations.metrics.ScriptedMetricAggregationBuilder;
import org.opensearch.search.aggregations.metrics.StatsAggregationBuilder;
import org.opensearch.search.aggregations.metrics.SumAggregationBuilder;
import org.opensearch.search.aggregations.metrics.TopHitsAggregationBuilder;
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
 * plugin registers is refused. The compound queries {@code bool}, {@code constant_score}, {@code dis_max} and
 * {@code boosting} are walked, and so are the filters of {@code filter} and {@code filters} aggregations and all
 * sub-aggregations. A terms lookup is refused. When a check accepts {@code more_like_this} or {@code geo_shape}, a
 * {@code more_like_this} query with documents and a {@code geo_shape} query with an indexed shape are still refused.
 * Scripts in aggregations, pipeline aggregations, and script and nested sorts are refused. The query types
 * {@code wrapper}, {@code template} and {@code percolate} are refused in every check.
 * <p>
 * The check covers the source only. The plugin sets the indices of the request, and must not pass a request-level
 * search pipeline ({@code ?search_pipeline=}), routing or preference from the user.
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

    /** Top-level keys whose queries the check walks. */
    public static final Set<String> WALKED_KEYS = Set.of("query", "post_filter", "sort", "aggregations");

    /** Top-level keys that hold no query, script or pipeline, and that a check can accept. */
    public static final Set<String> INERT_KEYS = Set
        .of(
            "from",
            "size",
            "_source",
            "timeout",
            "track_total_hits",
            "track_scores",
            "min_score",
            "terminate_after",
            "version",
            "seq_no_primary_term",
            "explain",
            "stored_fields",
            "docvalue_fields",
            "fields",
            "search_after",
            "slice",
            "indices_boost",
            "profile",
            "stats"
        );

    /** Query types that run another query given as text or that read other documents, refused in every check. */
    private static final Set<String> ALWAYS_REFUSED_QUERIES = Set.of("wrapper", "template", "percolate");

    /** Compound queries that the check walks, so they may also be listed as accepted. */
    private static final Set<Class<? extends QueryBuilder>> WALKED_QUERIES = Set
        .of(BoolQueryBuilder.class, ConstantScoreQueryBuilder.class, DisMaxQueryBuilder.class, BoostingQueryBuilder.class);

    /** Aggregations whose queries the check walks. */
    private static final Set<Class<? extends AggregationBuilder>> WALKED_AGGREGATIONS = Set
        .of(FilterAggregationBuilder.class, FiltersAggregationBuilder.class);

    /** Aggregations that hold queries, sorts or scripts that the check does not walk. */
    private static final Set<Class<? extends AggregationBuilder>> UNWALKED_AGGREGATIONS = Set
        .of(TopHitsAggregationBuilder.class, AdjacencyMatrixAggregationBuilder.class, ScriptedMetricAggregationBuilder.class);

    private static final SearchSourceCheck DEFAULT = new SearchSourceCheck(DEFAULT_SOURCE_KEYS, DEFAULT_LEAF_QUERIES, Set.of());

    private final Set<String> sourceKeys;
    private final Set<Class<? extends QueryBuilder>> leafQueries;
    private final Set<Class<? extends AggregationBuilder>> aggregations;

    private SearchSourceCheck(
        Set<String> sourceKeys,
        Set<Class<? extends QueryBuilder>> leafQueries,
        Set<Class<? extends AggregationBuilder>> aggregations
    ) {
        Objects.requireNonNull(sourceKeys, "sourceKeys");
        Objects.requireNonNull(leafQueries, "leafQueries");
        Objects.requireNonNull(aggregations, "aggregations");
        for (String key : sourceKeys) {
            if ("aggs".equals(key)) {
                throw new IllegalArgumentException("The source writes [aggs] as [aggregations]; accept [aggregations] instead.");
            }
            if (WALKED_KEYS.contains(key) == false && INERT_KEYS.contains(key) == false) {
                throw new IllegalArgumentException("The source key [" + key + "] cannot be accepted, because the check does not read it.");
            }
        }
        for (Class<? extends QueryBuilder> type : leafQueries) {
            if (WALKED_QUERIES.contains(type) == false && holdsQueries(type)) {
                throw new IllegalArgumentException("The query type [" + type.getName() + "] holds inner queries, so it cannot be a leaf.");
            }
            if (type == WrapperQueryBuilder.class || type == TemplateQueryBuilder.class) {
                throw new IllegalArgumentException("The query type [" + type.getName() + "] is refused in every check.");
            }
        }
        for (Class<? extends AggregationBuilder> type : aggregations) {
            if (UNWALKED_AGGREGATIONS.contains(type) || (WALKED_AGGREGATIONS.contains(type) == false && holdsQueries(type))) {
                throw new IllegalArgumentException(
                    "The aggregation type [" + type.getName() + "] holds parts that the check does not read."
                );
            }
        }
        // Set.copyOf rejects null elements, and later changes to the caller's sets do not change the check.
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
     * @param sourceKeys the accepted top-level keys, from {@link #WALKED_KEYS} and {@link #INERT_KEYS}
     * @param leafQueries the accepted queries without children; each must hold no inner query and read no other
     *     document; the walked compound queries are always accepted
     * @param aggregations the accepted aggregations, used only when {@code aggregations} is an accepted key
     * @return the check
     * @throws IllegalArgumentException if a key, query type or aggregation type holds parts the check does not read
     * @throws NullPointerException if an argument or an element is null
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
     * Checks a search source and throws when a part is refused.
     *
     * @param source the search source that the user supplied; null is accepted
     * @throws IllegalArgumentException naming the first refused part and the accepted source fields
     */
    public void ensureAccepted(SearchSourceBuilder source) {
        Optional<String> refused = refusedPart(source);
        if (refused.isPresent()) {
            throw new IllegalArgumentException(
                "The search source part [" + refused.get() + "] is not accepted. Accepted source fields: " + acceptedKeysText()
            );
        }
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
            return Optional.of("pipeline aggregation [" + pipelines.iterator().next().getType() + "]");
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
            return Optional.of("script in aggregation [" + aggregation.getType() + "]");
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

    /** Whether a type exposes a query, or a collection or array of queries, through a public getter. */
    private static boolean holdsQueries(Class<?> type) {
        for (Method method : type.getMethods()) {
            if (method.getParameterCount() != 0 || method.getDeclaringClass() == Object.class) {
                continue;
            }
            Class<?> returned = method.getReturnType();
            if (QueryBuilder.class.isAssignableFrom(returned)
                || (returned.isArray() && QueryBuilder.class.isAssignableFrom(returned.getComponentType()))
                || holdsQueryTypeArgument(method.getGenericReturnType())) {
                return true;
            }
        }
        return false;
    }

    private static boolean holdsQueryTypeArgument(Type type) {
        if (type instanceof ParameterizedType parameterized) {
            for (Type argument : parameterized.getActualTypeArguments()) {
                if (holdsQueryTypeArgument(argument)) {
                    return true;
                }
            }
            return false;
        }
        if (type instanceof WildcardType wildcard) {
            for (Type bound : wildcard.getUpperBounds()) {
                if (holdsQueryTypeArgument(bound)) {
                    return true;
                }
            }
            return false;
        }
        return type instanceof Class<?> raw && QueryBuilder.class.isAssignableFrom(raw);
    }
}
