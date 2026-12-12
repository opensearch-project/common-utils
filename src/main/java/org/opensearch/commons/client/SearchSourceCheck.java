/*
 * Copyright OpenSearch Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.opensearch.commons.client;

import java.io.IOException;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.opensearch.common.xcontent.XContentHelper;
import org.opensearch.common.xcontent.XContentType;
import org.opensearch.core.xcontent.DeprecationHandler;
import org.opensearch.core.xcontent.NamedXContentRegistry;
import org.opensearch.core.xcontent.XContentParser;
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
 * The check accepts only reviewed parts: top-level keys, and query and aggregation types matched by exact class, so a
 * subclass that a plugin registers is refused. It walks {@code bool}, {@code constant_score}, {@code dis_max},
 * {@code boosting}, the filters of {@code filter} and {@code filters} aggregations, and sub-aggregations. The query
 * types {@code wrapper}, {@code template} and {@code percolate} are refused in every check. In an accepted type, it
 * refuses a terms lookup, a {@code more_like_this} query with documents, a {@code geo_shape} query with an indexed
 * shape, and a script in an aggregation. It also refuses pipeline aggregations, and script and nested sorts.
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

    /**
     * Aggregations that the default allowlist holds, and the upper limit of the aggregations that {@link #of} accepts.
     */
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

    /** Compound queries that the check walks. */
    private static final Set<Class<? extends QueryBuilder>> WALKED_QUERIES = Set
        .of(BoolQueryBuilder.class, ConstantScoreQueryBuilder.class, DisMaxQueryBuilder.class, BoostingQueryBuilder.class);

    /**
     * Query types that {@link #of} accepts: leaf types with no inner query, whose forms that read other documents the
     * check refuses, and the compound types that the check walks.
     */
    private static final Set<Class<? extends QueryBuilder>> REVIEWED_LEAF_QUERIES = Stream
        .of(DEFAULT_LEAF_QUERIES, WALKED_QUERIES, Set.of(MoreLikeThisQueryBuilder.class, GeoShapeQueryBuilder.class))
        .flatMap(Set::stream)
        .collect(Collectors.toUnmodifiableSet());

    /** Aggregation types that {@link #of} accepts, whose queries, scripts and sub-aggregations the check reads. */
    private static final Set<Class<? extends AggregationBuilder>> REVIEWED_AGGREGATIONS = DEFAULT_AGGREGATIONS;

    private static final SearchSourceCheck DEFAULT = new SearchSourceCheck(DEFAULT_SOURCE_KEYS, DEFAULT_LEAF_QUERIES, Set.of());

    private final Set<String> sourceKeys;
    private final Set<Class<? extends QueryBuilder>> leafQueries;
    private final Set<Class<? extends AggregationBuilder>> aggregations;
    private final String acceptedKeysText;

    private SearchSourceCheck(
        Set<String> sourceKeys,
        Set<Class<? extends QueryBuilder>> leafQueries,
        Set<Class<? extends AggregationBuilder>> aggregations
    ) {
        this.sourceKeys = copy(sourceKeys, "sourceKeys");
        this.leafQueries = copy(leafQueries, "leafQueries");
        this.aggregations = copy(aggregations, "aggregations");
        for (String key : this.sourceKeys) {
            if ("aggs".equals(key)) {
                throw new IllegalArgumentException("The source writes [aggs] as [aggregations]; accept [aggregations] instead.");
            }
            if (WALKED_KEYS.contains(key) == false && INERT_KEYS.contains(key) == false) {
                throw new IllegalArgumentException("The source key [" + key + "] cannot be accepted, because the check does not read it.");
            }
        }
        for (Class<? extends QueryBuilder> type : this.leafQueries) {
            if (REVIEWED_LEAF_QUERIES.contains(type) == false) {
                throw new IllegalArgumentException(
                    "The query type ["
                        + type.getName()
                        + "] cannot be accepted. Accepted: the default leaf queries, "
                        + "more_like_this, geo_shape, bool, constant_score, dis_max and boosting."
                );
            }
        }
        for (Class<? extends AggregationBuilder> type : this.aggregations) {
            if (REVIEWED_AGGREGATIONS.contains(type) == false) {
                throw new IllegalArgumentException(
                    "The aggregation type [" + type.getName() + "] cannot be accepted. Accepted: the default aggregations."
                );
            }
        }
        this.acceptedKeysText = String.join(", ", new TreeSet<>(this.sourceKeys));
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
     * @param leafQueries the accepted query types, from {@link #DEFAULT_LEAF_QUERIES}, {@code more_like_this},
     *     {@code geo_shape} and the walked compound types
     * @param aggregations the accepted aggregations, from {@link #DEFAULT_AGGREGATIONS}, used only when
     *     {@code aggregations} is an accepted key
     * @return the check
     * @throws IllegalArgumentException if a key or type is not one the check reads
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
        return acceptedKeysText;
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
        return refusedKey(source)
            .or(() -> refusedSort(source))
            .or(() -> source.query() == null ? Optional.empty() : refusedQuery(source.query()))
            .or(() -> source.postFilter() == null ? Optional.empty() : refusedQuery(source.postFilter()))
            .or(
                () -> source.aggregations() == null
                    ? Optional.empty()
                    : refusedAggregations(
                        source.aggregations().getAggregatorFactories(),
                        source.aggregations().getPipelineAggregatorFactories()
                    )
            );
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
                "The search source part [" + refused.get() + "] is not accepted. Accepted source fields: " + acceptedKeysText
            );
        }
    }

    /**
     * Names the first refused top-level key in source order. The keys are read back from the serialized source, so a
     * key added to the source later is refused until it is reviewed. The source does not write a timeout of -1, so the
     * timeout is also read directly.
     */
    private Optional<String> refusedKey(SearchSourceBuilder source) {
        try (
            XContentParser parser = XContentHelper
                .createParser(
                    NamedXContentRegistry.EMPTY,
                    DeprecationHandler.IGNORE_DEPRECATIONS,
                    XContentHelper.toXContent(source, XContentType.JSON, false),
                    XContentType.JSON
                )
        ) {
            parser.nextToken();
            while (parser.nextToken() == XContentParser.Token.FIELD_NAME) {
                String key = parser.currentName();
                if (sourceKeys.contains(key) == false) {
                    return Optional.of("source field [" + key + "]");
                }
                parser.nextToken();
                parser.skipChildren();
            }
        } catch (IOException | RuntimeException e) {
            return Optional.of("a source that cannot be read back");
        }
        if (source.timeout() != null && sourceKeys.contains("timeout") == false) {
            return Optional.of("source field [timeout]");
        }
        return Optional.empty();
    }

    private static <T> Set<T> copy(Set<T> values, String name) {
        Objects.requireNonNull(values, name);
        for (T value : values) {
            Objects.requireNonNull(value, () -> "An element of " + name + " is null.");
        }
        return Set.copyOf(values);
    }

    private static Optional<String> refusedSort(SearchSourceBuilder source) {
        if (source.sorts() == null) {
            return Optional.empty();
        }
        return source
            .sorts()
            .stream()
            .filter(sort -> isAcceptedSort(sort) == false)
            .findFirst()
            .map(sort -> "sort [" + sort.getWriteableName() + "]");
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
        Class<?> type = query.getClass();
        if (type == BoolQueryBuilder.class) {
            BoolQueryBuilder bool = (BoolQueryBuilder) query;
            return firstRefused(Stream.of(bool.must(), bool.should(), bool.mustNot(), bool.filter()).flatMap(Collection::stream));
        }
        if (type == ConstantScoreQueryBuilder.class) {
            return refusedQuery(((ConstantScoreQueryBuilder) query).innerQuery());
        }
        if (type == DisMaxQueryBuilder.class) {
            return firstRefused(((DisMaxQueryBuilder) query).innerQueries().stream());
        }
        if (type == BoostingQueryBuilder.class) {
            BoostingQueryBuilder boosting = (BoostingQueryBuilder) query;
            return firstRefused(Stream.of(boosting.positiveQuery(), boosting.negativeQuery()));
        }
        if (leafQueries.contains(type) == false) {
            return Optional.of("query [" + query.getName() + "]");
        }
        if (type == TermsQueryBuilder.class && ((TermsQueryBuilder) query).termsLookup() != null) {
            return Optional.of("terms query with a lookup");
        }
        if (type == MoreLikeThisQueryBuilder.class
            && (((MoreLikeThisQueryBuilder) query).likeItems().length > 0 || ((MoreLikeThisQueryBuilder) query).unlikeItems().length > 0)) {
            return Optional.of("more_like_this query with documents");
        }
        if (type == GeoShapeQueryBuilder.class && ((GeoShapeQueryBuilder) query).indexedShapeId() != null) {
            return Optional.of("geo_shape query with an indexed shape");
        }
        return Optional.empty();
    }

    /** Checks the queries in order and stops at the first refusal. */
    private Optional<String> firstRefused(Stream<QueryBuilder> queries) {
        return queries.map(this::refusedQuery).flatMap(Optional::stream).findFirst();
    }

    private Optional<String> refusedAggregations(
        Collection<AggregationBuilder> aggregationBuilders,
        Collection<PipelineAggregationBuilder> pipelines
    ) {
        if (pipelines.isEmpty() == false) {
            return Optional.of("pipeline aggregation [" + pipelines.iterator().next().getType() + "]");
        }
        return aggregationBuilders.stream().map(this::refusedAggregation).flatMap(Optional::stream).findFirst();
    }

    private Optional<String> refusedAggregation(AggregationBuilder aggregation) {
        if (aggregations.contains(aggregation.getClass()) == false) {
            return Optional.of("aggregation [" + aggregation.getType() + "]");
        }
        if (aggregation instanceof ValuesSourceAggregationBuilder<?> valuesSource && valuesSource.script() != null) {
            return Optional.of("script in aggregation [" + aggregation.getType() + "]");
        }
        Optional<String> refused = Optional.empty();
        if (aggregation instanceof FilterAggregationBuilder filter) {
            refused = refusedQuery(filter.getFilter());
        } else if (aggregation instanceof FiltersAggregationBuilder filters) {
            refused = firstRefused(filters.filters().stream().map(FiltersAggregator.KeyedFilter::filter));
        }
        return refused.or(() -> refusedAggregations(aggregation.getSubAggregations(), aggregation.getPipelineAggregations()));
    }
}
