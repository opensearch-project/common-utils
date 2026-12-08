/*
 * Copyright OpenSearch Contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package org.opensearch.commons.alerting.model

import org.opensearch.Version
import org.opensearch.common.lucene.uid.Versions
import org.opensearch.commons.alerting.alerts.AlertError
import org.opensearch.commons.alerting.model.Monitor.Companion.suppressWarning
import org.opensearch.commons.alerting.util.IndexUtils.Companion.NO_SCHEMA_VERSION
import org.opensearch.commons.alerting.util.backendRolesOnlyUserField
import org.opensearch.commons.alerting.util.instant
import org.opensearch.commons.alerting.util.optionalTimeField
import org.opensearch.commons.alerting.util.optionalUserField
import org.opensearch.commons.authuser.User
import org.opensearch.core.common.io.stream.StreamInput
import org.opensearch.core.common.io.stream.StreamOutput
import org.opensearch.core.common.io.stream.Writeable
import org.opensearch.core.xcontent.ToXContent
import org.opensearch.core.xcontent.XContentBuilder
import org.opensearch.core.xcontent.XContentParser
import org.opensearch.core.xcontent.XContentParserUtils.ensureExpectedToken
import java.io.IOException
import java.time.Instant

data class Alert(
    val id: String = NO_ID,
    val version: Long = NO_VERSION,
    val schemaVersion: Int = NO_SCHEMA_VERSION,
    val monitorId: String,
    val workflowId: String,
    val workflowName: String,
    val monitorName: String,
    val monitorVersion: Long,
    val monitorUser: User?,
    val triggerId: String,
    val triggerName: String,
    val findingIds: List<String>,
    val relatedDocIds: List<String>,
    val state: State,
    val startTime: Instant,
    val endTime: Instant? = null,
    val lastNotificationTime: Instant? = null,
    val acknowledgedTime: Instant? = null,
    val errorMessage: String? = null,
    val errorHistory: List<AlertError>,
    val severity: String,
    val actionExecutionResults: List<ActionExecutionResult>,
    val aggregationResultBucket: AggregationResultBucket? = null,
    val executionId: String? = null,
    val associatedAlertIds: List<String>,
    val clusters: List<String>? = null,
    // these fields are specifically used for PPL Monitors
    // for now, Query-Level Monitors can support including
    // query results in Alerts by using these fields
    val query: String? = null,
    val queryResults: List<Map<String, Any?>> = listOf(),
    val target: Target? = null
) : Writeable, ToXContent {

    init {
        if (errorMessage != null) {
            require(state == State.DELETED || state == State.ERROR || state == State.AUDIT) {
                "Attempt to create an alert with an error in state: $state"
            }
        }
    }

    constructor(
        id: String = NO_ID,
        version: Long = NO_VERSION,
        schemaVersion: Int = NO_SCHEMA_VERSION,
        monitorId: String,
        workflowId: String,
        workflowName: String,
        monitorName: String,
        monitorVersion: Long,
        monitorUser: User?,
        triggerId: String,
        triggerName: String,
        findingIds: List<String>,
        relatedDocIds: List<String>,
        state: State,
        startTime: Instant,
        endTime: Instant? = null,
        lastNotificationTime: Instant? = null,
        acknowledgedTime: Instant? = null,
        errorMessage: String? = null,
        errorHistory: List<AlertError>,
        severity: String,
        actionExecutionResults: List<ActionExecutionResult>,
        aggregationResultBucket: AggregationResultBucket? = null,
        executionId: String? = null,
        associatedAlertIds: List<String>,
        clusters: List<String>? = null
    ) : this (
        id = id,
        version = version,
        schemaVersion = schemaVersion,
        monitorId = monitorId,
        workflowId = workflowId,
        workflowName = workflowName,
        monitorName = monitorName,
        monitorVersion = monitorVersion,
        monitorUser = monitorUser,
        triggerId = triggerId,
        triggerName = triggerName,
        findingIds = findingIds,
        relatedDocIds = relatedDocIds,
        state = state,
        startTime = startTime,
        endTime = endTime,
        lastNotificationTime = lastNotificationTime,
        acknowledgedTime = acknowledgedTime,
        errorMessage = errorMessage,
        errorHistory = errorHistory,
        severity = severity,
        actionExecutionResults = actionExecutionResults,
        aggregationResultBucket = aggregationResultBucket,
        executionId = executionId,
        associatedAlertIds = associatedAlertIds,
        clusters = clusters,
        query = null,
        queryResults = listOf()
    )

    constructor(
        startTime: Instant,
        lastNotificationTime: Instant?,
        state: State = State.ACTIVE,
        errorMessage: String? = null,
        schemaVersion: Int = NO_SCHEMA_VERSION,
        executionId: String,
        chainedAlertTrigger: ChainedAlertTrigger,
        workflow: Workflow,
        associatedAlertIds: List<String>,
        clusters: List<String>? = null
    ) : this(
        monitorId = NO_ID,
        monitorName = "",
        monitorVersion = NO_VERSION,
        monitorUser = workflow.user,
        triggerId = chainedAlertTrigger.id,
        triggerName = chainedAlertTrigger.name,
        state = state,
        startTime = startTime,
        lastNotificationTime = lastNotificationTime,
        errorMessage = errorMessage,
        errorHistory = emptyList(),
        severity = chainedAlertTrigger.severity,
        actionExecutionResults = emptyList(),
        schemaVersion = schemaVersion,
        aggregationResultBucket = null,
        findingIds = emptyList(),
        relatedDocIds = emptyList(),
        executionId = executionId,
        workflowId = workflow.id,
        workflowName = workflow.name,
        associatedAlertIds = associatedAlertIds,
        clusters = clusters,
        query = null,
        queryResults = listOf()
    )

    // constructor for Alerts from QueryLevelMonitorRunner
    // this monitor runner runs Query-level, Cluster Metrics, and PPL Monitors
    constructor(
        monitor: Monitor,
        trigger: Trigger,
        startTime: Instant,
        lastNotificationTime: Instant?,
        state: State = State.ACTIVE,
        errorMessage: String? = null,
        errorHistory: List<AlertError> = mutableListOf(),
        actionExecutionResults: List<ActionExecutionResult> = mutableListOf(),
        schemaVersion: Int = NO_SCHEMA_VERSION,
        executionId: String? = null,
        workflowId: String? = null,
        clusters: List<String>? = null,
        query: String? = null,
        queryResults: List<Map<String, Any?>> = listOf()
    ) : this(
        monitorId = monitor.id,
        monitorName = monitor.name,
        monitorVersion = monitor.version,
        monitorUser = monitor.user,
        triggerId = trigger.id,
        triggerName = trigger.name,
        state = state,
        startTime = startTime,
        lastNotificationTime = lastNotificationTime,
        errorMessage = errorMessage,
        errorHistory = errorHistory,
        severity = trigger.severity,
        actionExecutionResults = actionExecutionResults,
        schemaVersion = schemaVersion,
        aggregationResultBucket = null,
        findingIds = emptyList(),
        relatedDocIds = emptyList(),
        executionId = executionId,
        workflowId = workflowId ?: "",
        workflowName = "",
        associatedAlertIds = emptyList(),
        clusters = clusters,
        query = query,
        queryResults = queryResults,
        target = monitor.target
    )

    constructor(
        monitor: Monitor,
        trigger: BucketLevelTrigger,
        startTime: Instant,
        lastNotificationTime: Instant?,
        state: State = State.ACTIVE,
        errorMessage: String? = null,
        errorHistory: List<AlertError> = mutableListOf(),
        actionExecutionResults: List<ActionExecutionResult> = mutableListOf(),
        schemaVersion: Int = NO_SCHEMA_VERSION,
        findingIds: List<String> = emptyList(),
        executionId: String? = null,
        workflowId: String? = null,
        clusters: List<String>? = null
    ) : this(
        monitorId = monitor.id,
        monitorName = monitor.name,
        monitorVersion = monitor.version,
        monitorUser = monitor.user,
        triggerId = trigger.id,
        triggerName = trigger.name,
        state = state,
        startTime = startTime,
        lastNotificationTime = lastNotificationTime,
        errorMessage = errorMessage,
        errorHistory = errorHistory,
        severity = trigger.severity,
        actionExecutionResults = actionExecutionResults,
        schemaVersion = schemaVersion,
        aggregationResultBucket = null,
        findingIds = findingIds,
        relatedDocIds = emptyList(),
        executionId = executionId,
        workflowId = workflowId ?: "",
        workflowName = "",
        associatedAlertIds = emptyList(),
        clusters = clusters,
        query = null,
        queryResults = listOf(),
        target = monitor.target
    )

    constructor(
        monitor: Monitor,
        trigger: BucketLevelTrigger,
        startTime: Instant,
        lastNotificationTime: Instant?,
        state: State = State.ACTIVE,
        errorMessage: String? = null,
        errorHistory: List<AlertError> = mutableListOf(),
        actionExecutionResults: List<ActionExecutionResult> = mutableListOf(),
        schemaVersion: Int = NO_SCHEMA_VERSION,
        aggregationResultBucket: AggregationResultBucket,
        findingIds: List<String> = emptyList(),
        executionId: String? = null,
        workflowId: String? = null,
        clusters: List<String>? = null
    ) : this(
        monitorId = monitor.id,
        monitorName = monitor.name,
        monitorVersion = monitor.version,
        monitorUser = monitor.user,
        triggerId = trigger.id,
        triggerName = trigger.name,
        state = state,
        startTime = startTime,
        lastNotificationTime = lastNotificationTime,
        errorMessage = errorMessage,
        errorHistory = errorHistory,
        severity = trigger.severity,
        actionExecutionResults = actionExecutionResults,
        schemaVersion = schemaVersion,
        aggregationResultBucket = aggregationResultBucket,
        findingIds = findingIds,
        relatedDocIds = emptyList(),
        executionId = executionId,
        workflowId = workflowId ?: "",
        workflowName = "",
        associatedAlertIds = emptyList(),
        clusters = clusters,
        query = null,
        queryResults = listOf(),
        target = monitor.target
    )

    constructor(
        id: String = NO_ID,
        monitor: Monitor,
        trigger: DocumentLevelTrigger,
        findingIds: List<String>,
        relatedDocIds: List<String>,
        startTime: Instant,
        lastNotificationTime: Instant?,
        state: State = State.ACTIVE,
        errorMessage: String? = null,
        errorHistory: List<AlertError> = mutableListOf(),
        actionExecutionResults: List<ActionExecutionResult> = mutableListOf(),
        schemaVersion: Int = NO_SCHEMA_VERSION,
        executionId: String? = null,
        workflowId: String? = null,
        clusters: List<String>? = null
    ) : this(
        id = id,
        monitorId = monitor.id,
        monitorName = monitor.name,
        monitorVersion = monitor.version,
        monitorUser = monitor.user,
        triggerId = trigger.id,
        triggerName = trigger.name,
        state = state,
        startTime = startTime,
        lastNotificationTime = lastNotificationTime,
        errorMessage = errorMessage,
        errorHistory = errorHistory,
        severity = trigger.severity,
        actionExecutionResults = actionExecutionResults,
        schemaVersion = schemaVersion,
        aggregationResultBucket = null,
        findingIds = findingIds,
        relatedDocIds = relatedDocIds,
        executionId = executionId,
        workflowId = workflowId ?: "",
        workflowName = "",
        associatedAlertIds = emptyList(),
        clusters = clusters,
        query = null,
        queryResults = listOf(),
        target = monitor.target
    )

    constructor(
        id: String = NO_ID,
        monitor: Monitor,
        trigger: NoOpTrigger,
        startTime: Instant,
        lastNotificationTime: Instant?,
        state: State = State.ERROR,
        errorMessage: String,
        errorHistory: List<AlertError> = mutableListOf(),
        schemaVersion: Int = NO_SCHEMA_VERSION,
        workflowId: String? = null,
        executionId: String?,
        clusters: List<String>? = null
    ) : this(
        id = id,
        monitorId = monitor.id,
        monitorName = monitor.name,
        workflowName = "",
        monitorVersion = monitor.version,
        monitorUser = monitor.user,
        triggerId = trigger.id,
        triggerName = trigger.name,
        state = state,
        startTime = startTime,
        lastNotificationTime = lastNotificationTime,
        errorMessage = errorMessage,
        errorHistory = errorHistory,
        severity = trigger.severity,
        actionExecutionResults = listOf(),
        schemaVersion = schemaVersion,
        aggregationResultBucket = null,
        findingIds = listOf(),
        relatedDocIds = listOf(),
        workflowId = workflowId ?: "",
        executionId = executionId,
        associatedAlertIds = emptyList(),
        clusters = clusters,
        query = null,
        queryResults = listOf(),
        target = monitor.target
    )

    enum class State {
        ACTIVE, ACKNOWLEDGED, COMPLETED, ERROR, DELETED,

        // Alerts are created in audit state when they are generated by delegate monitors of a workflow.
        // since chained alerts can be configured and acknowledged, the underlying monitors' alerts are simply
        // for evaluating chained alert triggers and auditing purpose.
        // Audit state alerts will be created in the history index and do not need to be acknowledged by users.
        AUDIT
    }

    @Throws(IOException::class)
    constructor(sin: StreamInput) : this(
        id = sin.readString(),
        version = sin.readLong(),
        schemaVersion = sin.readInt(),
        monitorId = sin.readString(),
        workflowId = sin.readString(),
        workflowName = sin.readString(),
        monitorName = sin.readString(),
        monitorVersion = sin.readLong(),
        monitorUser = if (sin.readBoolean()) {
            User(sin)
        } else {
            null
        },
        triggerId = sin.readString(),
        triggerName = sin.readString(),
        findingIds = sin.readStringList(),
        relatedDocIds = sin.readStringList(),
        state = sin.readEnum(State::class.java),
        startTime = sin.readInstant(),
        endTime = sin.readOptionalInstant(),
        lastNotificationTime = sin.readOptionalInstant(),
        acknowledgedTime = sin.readOptionalInstant(),
        errorMessage = sin.readOptionalString(),
        errorHistory = sin.readList(::AlertError),
        severity = sin.readString(),
        actionExecutionResults = sin.readList(::ActionExecutionResult),
        aggregationResultBucket = if (sin.readBoolean()) AggregationResultBucket(sin) else null,
        executionId = sin.readOptionalString(),
        associatedAlertIds = sin.readStringList(),
        clusters = sin.readOptionalStringList(),
        query = if (sin.version.onOrAfter(Version.V_3_7_0)) {
            sin.readOptionalString()
        } else {
            null
        },
        queryResults = if (sin.version.onOrAfter(Version.V_3_7_0)) {
            sin.readList { input -> suppressWarning(input.readMap()) }
        } else {
            listOf()
        },
        target = if (sin.version.onOrAfter(Version.V_3_6_0)) {
            if (sin.readBoolean()) Target(sin) else null
        } else {
            null
        }
    )

    fun isAcknowledged(): Boolean = (state == State.ACKNOWLEDGED)

    @Throws(IOException::class)
    override fun writeTo(out: StreamOutput) {
        out.writeString(id)
        out.writeLong(version)
        out.writeInt(schemaVersion)
        out.writeString(monitorId)
        out.writeString(workflowId)
        out.writeString(workflowName)
        out.writeString(monitorName)
        out.writeLong(monitorVersion)
        out.writeBoolean(monitorUser != null)
        monitorUser?.writeTo(out)
        out.writeString(triggerId)
        out.writeString(triggerName)
        out.writeStringCollection(findingIds)
        out.writeStringCollection(relatedDocIds)
        out.writeEnum(state)
        out.writeInstant(startTime)
        out.writeOptionalInstant(endTime)
        out.writeOptionalInstant(lastNotificationTime)
        out.writeOptionalInstant(acknowledgedTime)
        out.writeOptionalString(errorMessage)
        out.writeCollection(errorHistory)
        out.writeString(severity)
        out.writeCollection(actionExecutionResults)
        if (aggregationResultBucket != null) {
            out.writeBoolean(true)
            aggregationResultBucket.writeTo(out)
        } else {
            out.writeBoolean(false)
        }
        out.writeOptionalString(executionId)
        out.writeStringCollection(associatedAlertIds)
        out.writeOptionalStringArray(clusters?.toTypedArray())
        if (out.version.onOrAfter(Version.V_3_7_0)) {
            out.writeOptionalString(query)
            out.writeCollection(queryResults) { output, map ->
                output.writeMap(map)
            }
        }
        if (out.version.onOrAfter(Version.V_3_6_0)) {
            out.writeBoolean(target != null)
            target?.writeTo(out)
        }
    }

    companion object {

        const val ALERT_ID_FIELD = "id"
        const val SCHEMA_VERSION_FIELD = "schema_version"
        const val ALERT_VERSION_FIELD = "version"
        const val MONITOR_ID_FIELD = "monitor_id"
        const val WORKFLOW_ID_FIELD = "workflow_id"
        const val WORKFLOW_NAME_FIELD = "workflow_name"
        const val MONITOR_VERSION_FIELD = "monitor_version"
        const val MONITOR_NAME_FIELD = "monitor_name"
        const val MONITOR_USER_FIELD = "monitor_user"
        const val TRIGGER_ID_FIELD = "trigger_id"
        const val TRIGGER_NAME_FIELD = "trigger_name"
        const val FINDING_IDS = "finding_ids"
        const val RELATED_DOC_IDS = "related_doc_ids"
        const val STATE_FIELD = "state"
        const val START_TIME_FIELD = "start_time"
        const val LAST_NOTIFICATION_TIME_FIELD = "last_notification_time"
        const val END_TIME_FIELD = "end_time"
        const val ACKNOWLEDGED_TIME_FIELD = "acknowledged_time"
        const val ERROR_MESSAGE_FIELD = "error_message"
        const val ALERT_HISTORY_FIELD = "alert_history"
        const val SEVERITY_FIELD = "severity"
        const val ACTION_EXECUTION_RESULTS_FIELD = "action_execution_results"
        const val EXECUTION_ID_FIELD = "execution_id"
        const val ASSOCIATED_ALERT_IDS_FIELD = "associated_alert_ids"
        const val BUCKET_KEYS = AggregationResultBucket.BUCKET_KEYS
        const val PARENTS_BUCKET_PATH = AggregationResultBucket.PARENTS_BUCKET_PATH
        const val CLUSTERS_FIELD = "clusters"
        const val QUERY_FIELD = "query"
        const val QUERY_RESULTS_FIELD = "query_results"
        const val TARGET_FIELD = "target"
        const val NO_ID = ""
        const val NO_VERSION = Versions.NOT_FOUND

        @JvmStatic
        @JvmOverloads
        @Throws(IOException::class)
        fun parse(xcp: XContentParser, id: String = NO_ID, version: Long = NO_VERSION): Alert {
            lateinit var monitorId: String
            var workflowId = ""
            var workflowName = ""
            var schemaVersion = NO_SCHEMA_VERSION
            lateinit var monitorName: String
            var monitorVersion: Long = Versions.NOT_FOUND
            var monitorUser: User? = null
            lateinit var triggerId: String
            lateinit var triggerName: String
            val findingIds = mutableListOf<String>()
            val relatedDocIds = mutableListOf<String>()
            lateinit var state: State
            lateinit var startTime: Instant
            lateinit var severity: String
            var endTime: Instant? = null
            var lastNotificationTime: Instant? = null
            var acknowledgedTime: Instant? = null
            var errorMessage: String? = null
            var executionId: String? = null
            val errorHistory: MutableList<AlertError> = mutableListOf()
            val actionExecutionResults: MutableList<ActionExecutionResult> = mutableListOf()
            var aggAlertBucket: AggregationResultBucket? = null
            val associatedAlertIds = mutableListOf<String>()
            val clusters = mutableListOf<String>()
            var query: String? = null
            var queryResults: List<Map<String, Any?>> = listOf()
            var target: Target? = null
            ensureExpectedToken(XContentParser.Token.START_OBJECT, xcp.currentToken(), xcp)
            while (xcp.nextToken() != XContentParser.Token.END_OBJECT) {
                val fieldName = xcp.currentName()
                xcp.nextToken()

                when (fieldName) {
                    MONITOR_ID_FIELD -> monitorId = xcp.text()
                    WORKFLOW_ID_FIELD -> workflowId = xcp.text()
                    WORKFLOW_NAME_FIELD -> workflowName = xcp.text()
                    SCHEMA_VERSION_FIELD -> schemaVersion = xcp.intValue()
                    MONITOR_NAME_FIELD -> monitorName = xcp.text()
                    MONITOR_VERSION_FIELD -> monitorVersion = xcp.longValue()
                    MONITOR_USER_FIELD ->
                        monitorUser = if (xcp.currentToken() == XContentParser.Token.VALUE_NULL) {
                            null
                        } else {
                            User.parse(xcp)
                        }
                    TRIGGER_ID_FIELD -> triggerId = xcp.text()
                    FINDING_IDS -> {
                        ensureExpectedToken(XContentParser.Token.START_ARRAY, xcp.currentToken(), xcp)
                        while (xcp.nextToken() != XContentParser.Token.END_ARRAY) {
                            findingIds.add(xcp.text())
                        }
                    }
                    RELATED_DOC_IDS -> {
                        ensureExpectedToken(XContentParser.Token.START_ARRAY, xcp.currentToken(), xcp)
                        while (xcp.nextToken() != XContentParser.Token.END_ARRAY) {
                            relatedDocIds.add(xcp.text())
                        }
                    }
                    STATE_FIELD -> state = State.valueOf(xcp.text())
                    TRIGGER_NAME_FIELD -> triggerName = xcp.text()
                    START_TIME_FIELD -> startTime = requireNotNull(xcp.instant())
                    END_TIME_FIELD -> endTime = xcp.instant()
                    LAST_NOTIFICATION_TIME_FIELD -> lastNotificationTime = xcp.instant()
                    ACKNOWLEDGED_TIME_FIELD -> acknowledgedTime = xcp.instant()
                    ERROR_MESSAGE_FIELD -> errorMessage = xcp.textOrNull()
                    EXECUTION_ID_FIELD -> executionId = xcp.textOrNull()
                    ASSOCIATED_ALERT_IDS_FIELD -> {
                        ensureExpectedToken(XContentParser.Token.START_ARRAY, xcp.currentToken(), xcp)
                        while (xcp.nextToken() != XContentParser.Token.END_ARRAY) {
                            associatedAlertIds.add(xcp.text())
                        }
                    }
                    ALERT_HISTORY_FIELD -> {
                        ensureExpectedToken(XContentParser.Token.START_ARRAY, xcp.currentToken(), xcp)
                        while (xcp.nextToken() != XContentParser.Token.END_ARRAY) {
                            errorHistory.add(AlertError.parse(xcp))
                        }
                    }
                    SEVERITY_FIELD -> severity = xcp.text()
                    ACTION_EXECUTION_RESULTS_FIELD -> {
                        ensureExpectedToken(XContentParser.Token.START_ARRAY, xcp.currentToken(), xcp)
                        while (xcp.nextToken() != XContentParser.Token.END_ARRAY) {
                            actionExecutionResults.add(ActionExecutionResult.parse(xcp))
                        }
                    }
                    AggregationResultBucket.CONFIG_NAME -> {
                        // If an Alert with aggAlertBucket contents is indexed into the alerts index first, then
                        // that field will be added to the mappings.
                        // In this case, that field will default to null when it isn't present for Alerts created by Query-Level Monitors
                        // (even though the toXContent doesn't output the field) so null is being accounted for here.
                        aggAlertBucket = if (xcp.currentToken() == XContentParser.Token.VALUE_NULL) {
                            null
                        } else {
                            AggregationResultBucket.parse(xcp)
                        }
                    }
                    CLUSTERS_FIELD -> {
                        ensureExpectedToken(XContentParser.Token.START_ARRAY, xcp.currentToken(), xcp)
                        while (xcp.nextToken() != XContentParser.Token.END_ARRAY) {
                            clusters.add(xcp.text())
                        }
                    }
                    QUERY_FIELD -> {
                        if (xcp.currentToken() != XContentParser.Token.VALUE_NULL) {
                            query = xcp.text()
                        }
                    }
                    QUERY_RESULTS_FIELD -> {
                        ensureExpectedToken(XContentParser.Token.START_ARRAY, xcp.currentToken(), xcp)
                        val resultsList = mutableListOf<Map<String, Any?>>()
                        while (xcp.nextToken() != XContentParser.Token.END_ARRAY) {
                            resultsList.add(xcp.map())
                        }
                        queryResults = resultsList
                    }
                    TARGET_FIELD -> target = if (xcp.currentToken() == XContentParser.Token.VALUE_NULL) {
                        null
                    } else {
                        Target.parse(xcp)
                    }
                }
            }

            return Alert(
                id = id,
                version = version,
                schemaVersion = schemaVersion,
                monitorId = requireNotNull(monitorId),
                monitorName = requireNotNull(monitorName),
                monitorVersion = monitorVersion,
                monitorUser = monitorUser,
                triggerId = requireNotNull(triggerId),
                triggerName = requireNotNull(triggerName),
                state = requireNotNull(state),
                startTime = requireNotNull(startTime),
                endTime = endTime,
                lastNotificationTime = lastNotificationTime,
                acknowledgedTime = acknowledgedTime,
                errorMessage = errorMessage,
                errorHistory = errorHistory,
                severity = severity,
                actionExecutionResults = actionExecutionResults,
                aggregationResultBucket = aggAlertBucket,
                findingIds = findingIds,
                relatedDocIds = relatedDocIds,
                executionId = executionId,
                workflowId = workflowId,
                workflowName = workflowName,
                associatedAlertIds = associatedAlertIds,
                clusters = if (clusters.size > 0) clusters else null,
                query = query,
                queryResults = queryResults,
                target = target
            )
        }

        @JvmStatic
        @Throws(IOException::class)
        fun readFrom(sin: StreamInput): Alert {
            return Alert(sin)
        }
    }

    override fun toXContent(builder: XContentBuilder, params: ToXContent.Params): XContentBuilder {
        return createXContentBuilder(builder, true)
    }

    fun toXContentWithUser(builder: XContentBuilder): XContentBuilder {
        return createXContentBuilder(builder, false)
    }

    /**
     * Same as [toXContent], except that the given backend roles are written under the monitor user field. Callers
     * are responsible for narrowing [visibleBackendRoles] down to the roles the requester is entitled to see.
     */
    fun toXContentWithBackendRoles(builder: XContentBuilder, visibleBackendRoles: List<String>): XContentBuilder {
        return createXContentBuilder(builder, true, visibleBackendRoles)
    }

    private fun createXContentBuilder(
        builder: XContentBuilder,
        secure: Boolean,
        visibleBackendRoles: List<String>? = null
    ): XContentBuilder {
        builder.startObject()
            .field(ALERT_ID_FIELD, id)
            .field(ALERT_VERSION_FIELD, version)
            .field(MONITOR_ID_FIELD, monitorId)
            .field(WORKFLOW_ID_FIELD, workflowId)
            .field(WORKFLOW_NAME_FIELD, workflowName)
            .field(ASSOCIATED_ALERT_IDS_FIELD, associatedAlertIds)
            .field(SCHEMA_VERSION_FIELD, schemaVersion)
            .field(MONITOR_VERSION_FIELD, monitorVersion)
            .field(MONITOR_NAME_FIELD, monitorName)
            .field(EXECUTION_ID_FIELD, executionId)

        if (!secure) {
            builder.optionalUserField(MONITOR_USER_FIELD, monitorUser)
        } else if (visibleBackendRoles != null) {
            builder.backendRolesOnlyUserField(MONITOR_USER_FIELD, visibleBackendRoles)
        }

        builder.field(TRIGGER_ID_FIELD, triggerId)
            .field(TRIGGER_NAME_FIELD, triggerName)
            .field(FINDING_IDS, findingIds.toTypedArray())
            .field(RELATED_DOC_IDS, relatedDocIds.toTypedArray())
            .field(STATE_FIELD, state)
            .field(ERROR_MESSAGE_FIELD, errorMessage)
            .field(ALERT_HISTORY_FIELD, errorHistory.toTypedArray())
            .field(SEVERITY_FIELD, severity)
            .field(ACTION_EXECUTION_RESULTS_FIELD, actionExecutionResults.toTypedArray())
            .optionalTimeField(START_TIME_FIELD, startTime)
            .optionalTimeField(LAST_NOTIFICATION_TIME_FIELD, lastNotificationTime)
            .optionalTimeField(END_TIME_FIELD, endTime)
            .optionalTimeField(ACKNOWLEDGED_TIME_FIELD, acknowledgedTime)
        aggregationResultBucket?.innerXContent(builder)

        if (!clusters.isNullOrEmpty()) builder.field(CLUSTERS_FIELD, clusters.toTypedArray())
        if (target != null) builder.field(TARGET_FIELD, target)

        if (!query.isNullOrEmpty()) builder.field(QUERY_FIELD, query)
        if (queryResults.isNotEmpty()) {
            builder.field(QUERY_RESULTS_FIELD, queryResults.toTypedArray())
        }

        builder.endObject()
        return builder
    }

    fun asTemplateArg(): Map<String, Any?> {
        return mapOf(
            ACKNOWLEDGED_TIME_FIELD to acknowledgedTime?.toEpochMilli(),
            ALERT_ID_FIELD to id,
            ALERT_VERSION_FIELD to version,
            END_TIME_FIELD to endTime?.toEpochMilli(),
            ERROR_MESSAGE_FIELD to errorMessage,
            EXECUTION_ID_FIELD to executionId,
            WORKFLOW_ID_FIELD to workflowId,
            WORKFLOW_NAME_FIELD to workflowName,
            ASSOCIATED_ALERT_IDS_FIELD to associatedAlertIds,
            LAST_NOTIFICATION_TIME_FIELD to lastNotificationTime?.toEpochMilli(),
            SEVERITY_FIELD to severity,
            START_TIME_FIELD to startTime.toEpochMilli(),
            STATE_FIELD to state.toString(),
            // Converting bucket keys to comma separated String to avoid manipulation in Action mustache templates
            BUCKET_KEYS to aggregationResultBucket?.bucketKeys?.joinToString(","),
            PARENTS_BUCKET_PATH to aggregationResultBucket?.parentBucketPath,
            FINDING_IDS to findingIds.joinToString(","),
            RELATED_DOC_IDS to relatedDocIds.joinToString(","),
            CLUSTERS_FIELD to clusters?.joinToString(","),
            QUERY_FIELD to query,
            QUERY_RESULTS_FIELD to queryResults
        )
    }
}
