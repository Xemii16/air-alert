package ua.alert.phone.network

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.firebase.messaging.FirebaseMessaging
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ua.alert.phone.R
import ua.alert.phone.data.AppPreferencesRepository
import ua.alert.phone.i18n.AppLocaleHelper
import ua.alert.phone.service.AirAlertFirebaseMessagingService
import ua.alert.phone.service.PhoneAlertAlarmService
import ua.alert.phone.service.PhoneWearMessageSender
import ua.alert.shared.ActiveAlertLevel
import ua.alert.shared.AlertEvent
import ua.alert.shared.AlertTransitionPolicy
import ua.alert.shared.DangerLevel
import ua.alert.shared.RegionNode
import ua.alert.shared.SelectedRegionConfig
import ua.alert.shared.ThreatType
import ua.alert.shared.WatchAction
import ua.alert.shared.WearServerStatus

data class RegionsSourceState(
    val isLoading: Boolean = false,
    val isLiveFromApi: Boolean = false,
    val stateCount: Int = 0,
    val errorMessage: String? = null
)

data class ServerPingInfo(
    val normalizedUrl: String,
    val serviceName: String,
    val apiVersion: Int,
    val ukraineAlarmConfigured: Boolean,
    val regionsCount: Int,
    val latencyMs: Long
)

class BackendClient private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val regionsCacheFile = File(appContext.filesDir, REGIONS_CACHE_FILE_NAME)
    private val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val topicSyncMutex = Mutex()
    @Volatile
    private var topicRetryJob: Job? = null

    private val _isServerConfigured = MutableStateFlow(loadIsServerConfigured())
    val isServerConfigured: StateFlow<Boolean> = _isServerConfigured.asStateFlow()

    private val _selectedRegion = MutableStateFlow(loadSelectedRegion())
    val selectedRegion: StateFlow<SelectedRegionConfig> = _selectedRegion.asStateFlow()

    private val _backendUrl = MutableStateFlow(loadBackendUrl())
    val backendUrl: StateFlow<String> = _backendUrl.asStateFlow()

    private val _regionsTree = MutableStateFlow(loadInitialRegions())
    val regionsTree: StateFlow<List<RegionNode>> = _regionsTree.asStateFlow()

    private val _isTopicSyncPending = MutableStateFlow(prefs.getBoolean(KEY_TOPIC_SYNC_PENDING, false))
    val isTopicSyncPending: StateFlow<Boolean> = _isTopicSyncPending.asStateFlow()

    private val _wearServerStatus = MutableStateFlow(WearServerStatus())
    val wearServerStatus: StateFlow<WearServerStatus> = _wearServerStatus.asStateFlow()

    @Volatile
    private var serverUnavailableSinceMs: Long? = null

    @Volatile
    private var serverOfflineNotified: Boolean = false

    private val _regionsSourceState = MutableStateFlow(
        RegionsSourceState(
            isLoading = false,
            isLiveFromApi = hasValidLiveCache(),
            stateCount = _regionsTree.value.size
        )
    )
    val regionsSourceState: StateFlow<RegionsSourceState> = _regionsSourceState.asStateFlow()

    init {
        AirAlertFirebaseMessagingService.initPersistedState(appContext)
    }

    private fun hasValidLiveCache(tree: List<RegionNode> = _regionsTree.value): Boolean {
        return regionsCacheFile.isFile &&
            tree.count { it.regionChildIds.isNotEmpty() } > 6
    }

    private fun isRegionsCacheFresh(): Boolean {
        if (!hasValidLiveCache()) return false
        val cachedAtMs = prefs.getLong(KEY_REGIONS_CACHED_AT_MS, 0L)
        return isRegionsCacheFreshTimestamp(cachedAtMs)
    }

    private fun readRegionsCacheFile(): String? {
        return try {
            if (regionsCacheFile.isFile) regionsCacheFile.readText(Charsets.UTF_8) else null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read regions cache file: ${e.message}")
            null
        }
    }

    private fun writeRegionsCacheFile(rawJson: String) {
        try {
            regionsCacheFile.parentFile?.mkdirs()
            val tempFile = File(regionsCacheFile.parentFile, "$REGIONS_CACHE_FILE_NAME.tmp")
            tempFile.writeText(rawJson, Charsets.UTF_8)
            if (regionsCacheFile.exists() && !regionsCacheFile.delete()) {
                Log.w(TAG, "Could not remove previous regions cache file before replace")
            }
            if (!tempFile.renameTo(regionsCacheFile)) {
                regionsCacheFile.writeText(rawJson, Charsets.UTF_8)
                tempFile.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to write regions cache file: ${e.message}")
        }
    }

    private fun deleteRegionsCacheFile() {
        try {
            if (regionsCacheFile.exists()) {
                regionsCacheFile.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to delete regions cache file: ${e.message}")
        }
    }

    private fun loadIsServerConfigured(): Boolean {
        return prefs.getBoolean(KEY_SERVER_CONFIGURED, false)
    }

    private fun loadSelectedRegion(): SelectedRegionConfig {
        val raw = prefs.getString(KEY_SELECTED_REGION, null) ?: return SelectedRegionConfig()
        return SelectedRegionConfig.fromJson(raw)
    }

    private fun loadBackendUrl(): String {
        return prefs.getString(KEY_BACKEND_URL, "") ?: ""
    }

    private fun loadInitialRegions(): List<RegionNode> {
        val fileCachedJson = readRegionsCacheFile()
        if (!fileCachedJson.isNullOrBlank()) {
            val parsed = RegionNode.parseStatesListOrEmpty(fileCachedJson)
            if (parsed.isNotEmpty()) return parsed
        }
        val legacyCachedJson = prefs.getString(KEY_CACHED_REGIONS_JSON, null)
        if (!legacyCachedJson.isNullOrBlank()) {
            val parsed = RegionNode.parseStatesListOrEmpty(legacyCachedJson)
            if (parsed.isNotEmpty()) {
                writeRegionsCacheFile(legacyCachedJson)
                prefs.edit()
                    .putLong(KEY_REGIONS_CACHED_AT_MS, System.currentTimeMillis())
                    .remove(KEY_CACHED_REGIONS_JSON)
                    .apply()
                return parsed
            }
        }
        return RegionNode.defaultUkraineRegions()
    }

    fun normalizeServerUrl(rawUrl: String): String = normalizeUrl(rawUrl)

    /**
     * Pings the candidate server and verifies it is an authentic Air-Alert backend
     * (/api/v1/ping with challenge echo and service="air-alert-backend").
     */
    suspend fun verifyServer(rawUrl: String): Result<ServerPingInfo> =
        withContext(Dispatchers.IO) {
            val localized = AppLocaleHelper.wrapContext(appContext)
            val normalizedUrl = normalizeServerUrl(rawUrl)

            if (normalizedUrl.isEmpty()) {
                return@withContext Result.failure(
                    IllegalArgumentException(localized.getString(R.string.error_enter_server_url))
                )
            }

            try {
                URL(normalizedUrl)
            } catch (_: Exception) {
                return@withContext Result.failure(
                    IllegalArgumentException(localized.getString(R.string.error_invalid_url))
                )
            }

            val startNs = System.nanoTime()
            try {
                val challenge = UUID.randomUUID().toString()
                val encodedChallenge = URLEncoder.encode(challenge, "UTF-8")
                val (code, body) = executeGet(
                    endpoint = "$normalizedUrl/api/v1/ping?challenge=$encodedChallenge",
                    authHeader = null
                )
                val latencyMs = (System.nanoTime() - startNs) / 1_000_000L

                if (code !in 200..299 || body.isNullOrBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException(localized.getString(R.string.error_server_http_ping, code))
                    )
                }

                validatePingJson(
                    body = body,
                    expectedChallenge = challenge,
                    normalizedUrl = normalizedUrl,
                    latencyMs = latencyMs
                )
            } catch (e: Exception) {
                Log.w(TAG, "Server ping failed for $normalizedUrl: ${e.message}")
                Result.failure(
                    IllegalStateException(localized.getString(R.string.error_server_unavailable))
                )
            }
        }

    /**
     * Verifies the server via /api/v1/ping, saves it as configured, and syncs
     * regions, device registration, Watch region, and initial alert status.
     */
    suspend fun verifyAndSaveServer(rawUrl: String): Result<ServerPingInfo> {
        val pingResult = verifyServer(rawUrl)
        if (pingResult.isFailure) return pingResult

        val info = pingResult.getOrThrow()
        saveBackendSettings(info.normalizedUrl, markConfigured = true)
        fetchRegionsFromBackend(forceRefresh = false)
        ensureTopicSubscriptions(_selectedRegion.value, forceResubscribe = true)
        val wearSender = PhoneWearMessageSender(appContext)
        wearSender.syncSetupState(true)
        wearSender.syncPreferences(AppPreferencesRepository.getInstance(appContext).preferences.value)
        wearSender.syncSelectedRegion(_selectedRegion.value)
        if (!_selectedRegion.value.isEmpty) {
            fetchCurrentAlertStatus(_selectedRegion.value)
        }
        return Result.success(info)
    }

    fun saveBackendSettings(url: String, markConfigured: Boolean = true) {
        val cleanedUrl = normalizeServerUrl(url)
        prefs.edit()
            .putString(KEY_BACKEND_URL, cleanedUrl)
            .putBoolean(KEY_SERVER_CONFIGURED, markConfigured && cleanedUrl.isNotEmpty())
            .apply()
        _backendUrl.value = cleanedUrl
        _isServerConfigured.value = markConfigured && cleanedUrl.isNotEmpty()
    }

    fun saveBackendUrl(url: String) {
        saveBackendSettings(url)
    }

    fun resetServerSetup() {
        prefs.edit().putBoolean(KEY_SERVER_CONFIGURED, false).apply()
        _isServerConfigured.value = false
    }

    suspend fun clearSelectedRegion(): Boolean {
        prefs.edit()
            .putString(KEY_SELECTED_REGION, SelectedRegionConfig.NONE.toJson())
            .putBoolean(KEY_TOPIC_SYNC_PENDING, true)
            .apply()
        _selectedRegion.value = SelectedRegionConfig.NONE
        _isTopicSyncPending.value = true
        AirAlertFirebaseMessagingService.clearAlertState(appContext)
        PhoneAlertAlarmService.cancelAlertNotifications(appContext)
        clientScope.launch {
            ensureTopicSubscriptions(SelectedRegionConfig.NONE)
        }
        clientScope.launch {
            val wearSender = PhoneWearMessageSender(appContext)
            wearSender.syncSelectedRegion(SelectedRegionConfig.NONE)
            wearSender.sendStopAlert()
        }
        return true
    }

    suspend fun updateSelectedRegion(newRegion: SelectedRegionConfig): Boolean {
        if (newRegion.isEmpty) {
            return clearSelectedRegion()
        }
        val regionChanged = newRegion.activeRegionId != _selectedRegion.value.activeRegionId
        prefs.edit()
            .putString(KEY_SELECTED_REGION, newRegion.toJson())
            .putBoolean(KEY_TOPIC_SYNC_PENDING, true)
            .apply()
        _selectedRegion.value = newRegion
        _isTopicSyncPending.value = true
        if (regionChanged) {
            AirAlertFirebaseMessagingService.clearAlertState(appContext)
            PhoneAlertAlarmService.cancelAlertNotifications(appContext)
        }
        clientScope.launch {
            ensureTopicSubscriptions(newRegion)
        }
        clientScope.launch {
            PhoneWearMessageSender(appContext).syncSelectedRegion(newRegion)
        }
        if (_isServerConfigured.value) {
            fetchCurrentAlertStatus(newRegion)
        }
        return true
    }

    suspend fun fetchRegionsFromBackend(forceRefresh: Boolean = false): List<RegionNode> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh && isRegionsCacheFresh()) {
                _regionsSourceState.value = RegionsSourceState(
                    isLoading = false,
                    isLiveFromApi = true,
                    stateCount = _regionsTree.value.size,
                    errorMessage = null
                )
                return@withContext _regionsTree.value
            }

            val baseUrl = _backendUrl.value.trim().trimEnd('/')
            if (baseUrl.isEmpty()) {
                return@withContext _regionsTree.value
            }

            _regionsSourceState.value = _regionsSourceState.value.copy(
                isLoading = true,
                errorMessage = null
            )

            val suffix = if (forceRefresh) "?refresh=true" else ""
            val endpoint = "$baseUrl/api/v1/regions$suffix"

            try {
                val resp = executeGetWithHeaders(
                    endpoint = endpoint,
                    authHeader = null
                )
                val code = resp.code
                val body = resp.body
                if (code in 200..299 && body != null) {
                    val parsed = RegionNode.parseStatesListOrEmpty(body)
                    val isLive = !resp.regionsSource.equals("fallback", ignoreCase = true)
                    if (parsed.isNotEmpty() && isLive) {
                        writeRegionsCacheFile(body)
                        prefs.edit()
                            .putLong(KEY_REGIONS_CACHED_AT_MS, System.currentTimeMillis())
                            .remove(KEY_CACHED_REGIONS_JSON)
                            .apply()
                        _regionsTree.value = parsed
                        _regionsSourceState.value = RegionsSourceState(
                            isLoading = false,
                            isLiveFromApi = true,
                            stateCount = parsed.size,
                            errorMessage = null
                        )
                        return@withContext parsed
                    }
                    if (parsed.isNotEmpty()) {
                        val localized = AppLocaleHelper.wrapContext(appContext)
                        val hasCachedLive = hasValidLiveCache()
                        if (!hasCachedLive) {
                            deleteRegionsCacheFile()
                            prefs.edit()
                                .remove(KEY_REGIONS_CACHED_AT_MS)
                                .remove(KEY_CACHED_REGIONS_JSON)
                                .apply()
                            _regionsTree.value = parsed
                        }
                        val fallbackMsg = resp.regionsError?.takeIf { it.isNotBlank() }?.let {
                            localized.getString(R.string.error_regions_fallback, it)
                        } ?: localized.getString(R.string.error_regions_fallback_generic)
                        _regionsSourceState.value = RegionsSourceState(
                            isLoading = false,
                            isLiveFromApi = hasCachedLive,
                            stateCount = _regionsTree.value.size,
                            errorMessage = fallbackMsg
                        )
                        return@withContext _regionsTree.value
                    }
                }
                val localized = AppLocaleHelper.wrapContext(appContext)
                val errMsg = when (code) {
                    401, 403 -> localized.getString(R.string.error_regions_forbidden, code)
                    else -> localized.getString(R.string.error_server_http, code)
                }
                Log.w(TAG, "Failed to load regions from $endpoint: HTTP $code")
                _regionsSourceState.value = RegionsSourceState(
                    isLoading = false,
                    isLiveFromApi = hasValidLiveCache(),
                    stateCount = _regionsTree.value.size,
                    errorMessage = errMsg
                )
            } catch (e: Exception) {
                Log.w(TAG, "Unable to reach $endpoint: ${e.message}")
                val localized = AppLocaleHelper.wrapContext(appContext)
                _regionsSourceState.value = RegionsSourceState(
                    isLoading = false,
                    isLiveFromApi = hasValidLiveCache(),
                    stateCount = _regionsTree.value.size,
                    errorMessage = localized.getString(R.string.error_server_unavailable_short)
                )
            }

            return@withContext _regionsTree.value
        }

    suspend fun fetchCurrentAlertStatus(
        region: SelectedRegionConfig = _selectedRegion.value,
        forceRefresh: Boolean = false
    ): Result<AlertEvent> = withContext(Dispatchers.IO) {
        if (region.isEmpty) {
            AirAlertFirebaseMessagingService.clearAlertState(appContext)
            return@withContext Result.success(buildAllClearEvent(region))
        }

        val localized = AppLocaleHelper.wrapContext(appContext)
        val baseUrl = _backendUrl.value.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException(localized.getString(R.string.error_server_not_configured))
            )
        }

        publishWearServerStatus(
            WearServerStatus(
                isAvailable = _wearServerStatus.value.isAvailable,
                isRefreshing = true,
                lastSyncMs = _wearServerStatus.value.lastSyncMs
            )
        )

        try {
            val suffix = if (forceRefresh) "?refresh=true" else ""
            val (code, body) = executeGet(
                endpoint = "$baseUrl/api/v1/alerts/${region.activeRegionId}$suffix",
                authHeader = null
            )
            if (code !in 200..299 || body == null) {
                recordServerFailure()
                return@withContext Result.failure(
                    IllegalStateException(localized.getString(R.string.error_server_http, code))
                )
            }
            recordServerSuccess()
            val finalEvent = parseBackendAlertStatus(body, region)
            val aggregatedEvent = syncAlertStateAndNotifyWatch(finalEvent, region)
            return@withContext Result.success(aggregatedEvent)
        } catch (e: Exception) {
            Log.w(TAG, "Error fetching active alert status: ${e.message}")
            recordServerFailure()
            return@withContext Result.failure(
                IllegalStateException(localized.getString(R.string.error_server_unavailable_short))
            )
        }
    }

    private suspend fun publishWearServerStatus(status: WearServerStatus) {
        _wearServerStatus.value = status
        PhoneWearMessageSender(appContext).syncServerStatus(status)
    }

    private suspend fun recordServerSuccess() {
        serverUnavailableSinceMs = null
        if (serverOfflineNotified) {
            serverOfflineNotified = false
            PhoneAlertAlarmService.cancelServerOfflineNotification(appContext)
        }
        publishWearServerStatus(
            WearServerStatus(
                isAvailable = true,
                isRefreshing = false,
                lastSyncMs = System.currentTimeMillis()
            )
        )
    }

    private suspend fun recordServerFailure() {
        val now = System.currentTimeMillis()
        val firstFailure = serverUnavailableSinceMs ?: now.also { serverUnavailableSinceMs = it }
        val offlineAlertEnabled = AppPreferencesRepository.getInstance(appContext)
            .preferences.value.serverOfflineAlertEnabled
        if (offlineAlertEnabled && !serverOfflineNotified && (now - firstFailure) >= SERVER_OFFLINE_ALERT_DELAY_MS) {
            serverOfflineNotified = true
            PhoneAlertAlarmService.showServerOfflineNotification(appContext)
        }
        publishWearServerStatus(
            WearServerStatus(
                isAvailable = false,
                isRefreshing = false,
                lastSyncMs = _wearServerStatus.value.lastSyncMs
            )
        )
    }

    private suspend fun syncAlertStateAndNotifyWatch(
        finalEvent: AlertEvent,
        region: SelectedRegionConfig
    ): AlertEvent {
        if (AlertTransitionPolicy.isIgnoredAlarmType(finalEvent.alarmType) ||
            finalEvent.threatType == ThreatType.INFO
        ) {
            return AirAlertFirebaseMessagingService.currentAlertState.value ?: finalEvent
        }

        val (previous, aggregatedEvent) = AirAlertFirebaseMessagingService.replaceStateFromPoll(
            context = appContext,
            selectedRegion = region,
            pollEvent = finalEvent
        )
        val watchAction = AlertTransitionPolicy.evaluate(previous, aggregatedEvent)
        AirAlertFirebaseMessagingService.dispatchAlertAction(appContext, watchAction, aggregatedEvent)
        return aggregatedEvent
    }

    private fun parseBackendAlertStatus(
        jsonBody: String,
        selected: SelectedRegionConfig
    ): AlertEvent {
        val obj = JSONObject(jsonBody)
        val rawAlertType = obj.optString("alarmType")
            .ifBlank { obj.optString("alertType", "AIR") }
        val levelsJson = obj.optJSONArray("activeAlertLevels")?.toString()
        val parsedLevels = ActiveAlertLevel.fromJsonArray(levelsJson, rawAlertType)

        val isActive = if (obj.has("activeAlertLevels")) {
            parsedLevels.isNotEmpty()
        } else {
            obj.optBoolean("isActive", false)
        }

        val regionId = obj.optString("regionId", selected.activeRegionId)
        val regionName = obj.optString("regionName").ifBlank { selected.activeRegionName }
        val threat = if (!isActive) ThreatType.ALL_CLEAR else ThreatType.fromApiType(rawAlertType)
        val dangerLevel = if (!isActive) {
            DangerLevel.GREEN
        } else {
            obj.optString("dangerLevel", "").takeIf { it.isNotBlank() }?.let {
                ActiveAlertLevel.parseDangerLevel(it)
            } ?: AlertEvent.computeOverallDangerLevel(true, parsedLevels, threat)
        }

        return AlertEvent(
            regionId = regionId,
            threatType = threat,
            dangerLevel = dangerLevel,
            region = regionName,
            title = threat.ukrainianLabel,
            text = threat.instructionText,
            timestamp = System.currentTimeMillis(),
            isActive = isActive && threat != ThreatType.ALL_CLEAR && threat != ThreatType.INFO,
            alarmType = threat.apiCode,
            activeAlertLevels = if (isActive) parsedLevels else emptyList()
        )
    }

    private fun buildAllClearEvent(region: SelectedRegionConfig): AlertEvent {
        return AlertEvent(
            regionId = region.activeRegionId,
            threatType = ThreatType.ALL_CLEAR,
            dangerLevel = DangerLevel.GREEN,
            region = region.activeRegionName,
            title = "Тривоги немає",
            text = "У обраному регіоні наразі безпечно",
            timestamp = System.currentTimeMillis(),
            isActive = false
        )
    }

    private data class HttpGetResponse(
        val code: Int,
        val body: String?,
        val regionsSource: String?,
        val regionsError: String?
    )

    private fun executeGet(endpoint: String, authHeader: String?): Pair<Int, String?> {
        val resp = executeGetWithHeaders(endpoint, authHeader)
        return resp.code to resp.body
    }

    private fun executeGetWithHeaders(endpoint: String, authHeader: String?): HttpGetResponse {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 3000
            readTimeout = 8000
            setRequestProperty("Accept", "application/json")
            if (!authHeader.isNullOrBlank()) {
                setRequestProperty("Authorization", authHeader)
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.let { BufferedReader(InputStreamReader(it)).use { r -> r.readText() } }
            val regionsSource = conn.getHeaderField("X-Regions-Source")
            val regionsError = conn.getHeaderField("X-Regions-Error")
            HttpGetResponse(code, body, regionsSource, regionsError)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun syncPendingTopicSubscriptionsIfNeeded(): Boolean {
        val region = _selectedRegion.value
        val desiredTopics = region.allSubscribedIds().map { "region_$it" }.toSet()
        val syncedTopics = prefs.getStringSet(KEY_SYNCED_FCM_TOPICS, emptySet()) ?: emptySet()
        val pending = prefs.getBoolean(KEY_TOPIC_SYNC_PENDING, false)
        if (!pending && syncedTopics == desiredTopics) {
            return true
        }
        return ensureTopicSubscriptions(region)
    }

    suspend fun ensureTopicSubscriptions(
        region: SelectedRegionConfig = _selectedRegion.value,
        forceResubscribe: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        topicSyncMutex.withLock {
            val messaging = try {
                FirebaseMessaging.getInstance()
            } catch (e: Exception) {
                Log.w(TAG, "FirebaseMessaging unavailable for topic sync: ${e.message}")
                markTopicSyncPending(true)
                scheduleTopicRetryLoop()
                return@withLock false
            }

            val desiredTopics = region.allSubscribedIds().map { "region_$it" }.toSet()
            val syncedTopics = (prefs.getStringSet(KEY_SYNCED_FCM_TOPICS, emptySet()) ?: emptySet())
                .toMutableSet()

            var allSucceeded = true

            // Unsubscribe from topics that belong to previously selected regions
            val staleTopics = syncedTopics - desiredTopics
            for (topic in staleTopics) {
                val ok = executeTopicOpWithRetry("unsubscribe:$topic") {
                    messaging.unsubscribeFromTopic(topic).await()
                }
                if (ok) {
                    syncedTopics.remove(topic)
                    saveSyncedTopics(syncedTopics)
                } else {
                    allSucceeded = false
                }
            }

            // Subscribe to missing topics (or all desired topics on forced refresh/token rotation)
            val topicsToSubscribe = if (forceResubscribe) desiredTopics else (desiredTopics - syncedTopics)
            for (topic in topicsToSubscribe) {
                val ok = executeTopicOpWithRetry("subscribe:$topic") {
                    messaging.subscribeToTopic(topic).await()
                }
                if (ok) {
                    syncedTopics.add(topic)
                    saveSyncedTopics(syncedTopics)
                } else {
                    allSucceeded = false
                }
            }

            markTopicSyncPending(!allSucceeded)
            if (allSucceeded) {
                topicRetryJob?.cancel()
                topicRetryJob = null
            } else {
                scheduleTopicRetryLoop()
            }
            allSucceeded
        }
    }

    private suspend fun executeTopicOpWithRetry(
        label: String,
        maxAttempts: Int = 3,
        block: suspend () -> Unit
    ): Boolean {
        val retryDelaysMs = longArrayOf(1_000L, 3_000L)
        for (attempt in 1..maxAttempts) {
            try {
                block()
                return true
            } catch (e: Exception) {
                Log.w(TAG, "FCM $label failed (attempt $attempt/$maxAttempts): ${e.message}")
                if (attempt < maxAttempts) {
                    delay(retryDelaysMs.getOrElse(attempt - 1) { 3_000L })
                }
            }
        }
        return false
    }

    private fun scheduleTopicRetryLoop() {
        if (topicRetryJob?.isActive == true) return
        topicRetryJob = clientScope.launch {
            val backoffScheduleMs = longArrayOf(5_000L, 15_000L, 45_000L, 120_000L)
            for (waitMs in backoffScheduleMs) {
                delay(waitMs)
                if (!prefs.getBoolean(KEY_TOPIC_SYNC_PENDING, false)) {
                    return@launch
                }
                val ok = ensureTopicSubscriptions(_selectedRegion.value)
                if (ok) {
                    return@launch
                }
            }
        }
    }

    private fun saveSyncedTopics(topics: Set<String>) {
        prefs.edit().putStringSet(KEY_SYNCED_FCM_TOPICS, topics.toSet()).apply()
    }

    private fun markTopicSyncPending(pending: Boolean) {
        prefs.edit().putBoolean(KEY_TOPIC_SYNC_PENDING, pending).apply()
        _isTopicSyncPending.value = pending
    }

    companion object {
        private const val TAG = "BackendClient"
        private const val EXPECTED_SERVICE_ID = "air-alert-backend"
        private const val PREFS_NAME = "air_alert_backend_prefs"
        private const val KEY_SELECTED_REGION = "selected_region_json"
        private const val KEY_BACKEND_URL = "backend_url"
        private const val KEY_CACHED_REGIONS_JSON = "cached_regions_json"
        private const val KEY_REGIONS_CACHED_AT_MS = "regions_cached_at_ms"
        private const val KEY_SERVER_CONFIGURED = "is_server_configured"
        private const val KEY_SYNCED_FCM_TOPICS = "synced_fcm_topics"
        private const val KEY_TOPIC_SYNC_PENDING = "topic_sync_pending"
        private const val REGIONS_CACHE_FILE_NAME = "regions_cache.json"
        private const val SERVER_OFFLINE_ALERT_DELAY_MS = 5L * 60L * 1000L
        const val REGIONS_CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L

        fun isRegionsCacheFreshTimestamp(
            cachedAtMs: Long,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean {
            return cachedAtMs > 0L && nowMs >= cachedAtMs && (nowMs - cachedAtMs) < REGIONS_CACHE_TTL_MS
        }

        @Volatile
        private var INSTANCE: BackendClient? = null

        fun normalizeUrl(rawUrl: String): String {
            var cleaned = rawUrl.trim()
            if (cleaned.isEmpty()) return ""
            if (!cleaned.startsWith("http://", ignoreCase = true) &&
                !cleaned.startsWith("https://", ignoreCase = true)
            ) {
                cleaned = "http://$cleaned"
            }
            cleaned = cleaned.trimEnd('/')
            if (cleaned.endsWith("/api/v1", ignoreCase = true)) {
                cleaned = cleaned.dropLast("/api/v1".length)
            }
            return cleaned.trimEnd('/')
        }

        fun validatePingJson(
            body: String,
            expectedChallenge: String,
            normalizedUrl: String,
            latencyMs: Long
        ): Result<ServerPingInfo> {
            val json = try {
                JSONObject(body)
            } catch (_: Exception) {
                return Result.failure(
                    IllegalStateException("Цей сервер не є сервером Air Alert (відповідь не JSON)")
                )
            }

            val service = json.optString("service", "")
            val status = json.optString("status", "")
            val apiVersion = json.optInt("apiVersion", 0)
            val echoedChallenge = json.optString("challenge", "")
            val regionsCount = json.optInt("regionsCount", 0)
            val uaConfigured = json.optBoolean("ukraineAlarmConfigured", false)

            if (service != EXPECTED_SERVICE_ID || status != "ok" || apiVersion < 1 || echoedChallenge != expectedChallenge) {
                return Result.failure(
                    IllegalStateException("Перевірку не пройдено: це сторонній сервер, не Air Alert Backend")
                )
            }

            return Result.success(
                ServerPingInfo(
                    normalizedUrl = normalizedUrl,
                    serviceName = service,
                    apiVersion = apiVersion,
                    ukraineAlarmConfigured = uaConfigured,
                    regionsCount = regionsCount,
                    latencyMs = latencyMs
                )
            )
        }

        fun getInstance(context: Context): BackendClient {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: BackendClient(context).also { INSTANCE = it }
            }
        }
    }
}
