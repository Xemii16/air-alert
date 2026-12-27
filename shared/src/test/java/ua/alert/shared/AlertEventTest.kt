package ua.alert.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AlertEventTest {

    @Test
    fun testAlertEventSerialization_redAirRaid() {
        val event = AlertEvent(
            regionId = "31",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.RED,
            region = "м. Київ",
            title = "Повітряна тривога!",
            text = "Негайно прямуйте до найближчого укриття!",
            timestamp = 1700000000000L,
            isActive = true
        )

        val json = event.toJson()
        val parsed = AlertEvent.fromJson(json)

        assertEquals(event.id, parsed.id)
        assertEquals("31", parsed.regionId)
        assertEquals(ThreatType.AIR_RAID, parsed.threatType)
        assertEquals(DangerLevel.RED, parsed.dangerLevel)
        assertEquals("м. Київ", parsed.region)
        assertEquals("Повітряна тривога!", parsed.title)
        assertEquals("Негайно прямуйте до найближчого укриття!", parsed.text)
        assertEquals(1700000000000L, parsed.timestamp)
        assertTrue(parsed.isActive)
    }

    @Test
    fun testThreatTypeFromApiType() {
        assertEquals(ThreatType.AIR_RAID, ThreatType.fromApiType("AIR"))
        assertEquals(ThreatType.AIR_RAID, ThreatType.fromApiType("air_raid"))
        assertEquals(ThreatType.ARTILLERY, ThreatType.fromApiType("ARTILLERY"))
        assertEquals(ThreatType.URBAN_FIGHTS, ThreatType.fromApiType("urban_fights"))
        assertEquals(ThreatType.CHEMICAL, ThreatType.fromApiType("CHEMICAL"))
        assertEquals(ThreatType.NUCLEAR, ThreatType.fromApiType("nuclear"))
        assertEquals(ThreatType.INFO, ThreatType.fromApiType("INFO"))
        assertEquals(ThreatType.ALL_CLEAR, ThreatType.fromApiType("ALL_CLEAR"))
    }

    @Test
    fun testAlertEventSerialization_multipleLevelsAndReasons() {
        val levels = listOf(
            ActiveAlertLevel(DangerLevel.YELLOW, "UAV activity", "2026-09-07T11:42:00Z", "AIR"),
            ActiveAlertLevel(DangerLevel.RED, "Missile threat", "2026-09-07T11:55:00Z", "AIR"),
            ActiveAlertLevel(DangerLevel.RED, "Ballistic missile threat", "2026-09-07T12:05:00Z", "AIR")
        )
        val event = AlertEvent(
            regionId = "14",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.RED,
            region = "Київська область",
            isActive = true,
            alarmType = "AIR",
            activeAlertLevels = levels,
            eventStatus = "Activate",
            eventReason = "Ballistic missile threat"
        )

        val parsed = AlertEvent.fromJson(event.toJson())
        assertEquals(3, parsed.activeAlertLevels.size)
        assertEquals(DangerLevel.RED, parsed.dangerLevel)
        assertEquals("Activate", parsed.eventStatus)
        assertEquals("Ballistic missile threat", parsed.eventReason)
        assertEquals(
            listOf("Missile threat", "Ballistic missile threat", "UAV activity"),
            parsed.displayReasons()
        )
    }

    @Test
    fun testAlertTransitionPolicyRules() {
        val infoEvent = AlertEvent(
            regionId = "14",
            threatType = ThreatType.INFO,
            dangerLevel = DangerLevel.YELLOW,
            alarmType = "INFO",
            isActive = true
        )
        assertEquals(WatchAction.NONE, AlertTransitionPolicy.evaluate(null, infoEvent))

        val yellowOnly = AlertEvent(
            regionId = "14",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.YELLOW,
            isActive = true,
            activeAlertLevels = listOf(ActiveAlertLevel(DangerLevel.YELLOW, "UAV activity", "", "AIR"))
        )
        assertEquals(WatchAction.TRIGGER_ALARM, AlertTransitionPolicy.evaluate(null, yellowOnly))

        val escalatedRed = yellowOnly.copy(
            dangerLevel = DangerLevel.RED,
            activeAlertLevels = yellowOnly.activeAlertLevels +
                ActiveAlertLevel(DangerLevel.RED, "Missile threat", "", "AIR")
        )
        assertEquals(WatchAction.TRIGGER_ALARM, AlertTransitionPolicy.evaluate(yellowOnly, escalatedRed))

        val secondRedAdded = escalatedRed.copy(
            activeAlertLevels = escalatedRed.activeAlertLevels +
                ActiveAlertLevel(DangerLevel.RED, "Ballistic missile threat", "", "AIR"),
            eventReason = "Ballistic missile threat"
        )
        assertEquals(WatchAction.TRIGGER_ALARM, AlertTransitionPolicy.evaluate(escalatedRed, secondRedAdded))

        // Partial DEACTIVATE keeps threat active -> SYNC_PASSIVE, not CLEAR
        assertEquals(WatchAction.SYNC_PASSIVE, AlertTransitionPolicy.evaluate(secondRedAdded, escalatedRed))
        assertEquals(WatchAction.SYNC_PASSIVE, AlertTransitionPolicy.evaluate(escalatedRed, yellowOnly))

        // Same items in reversed order -> NONE
        val reversedEscalated = escalatedRed.copy(activeAlertLevels = escalatedRed.activeAlertLevels.reversed())
        assertEquals(WatchAction.NONE, AlertTransitionPolicy.evaluate(escalatedRed, reversedEscalated))

        // Empty snapshot -> TRIGGER_CLEAR
        val allClear = AlertEvent(
            regionId = "14",
            threatType = ThreatType.ALL_CLEAR,
            dangerLevel = DangerLevel.GREEN,
            isActive = false,
            activeAlertLevels = emptyList()
        )
        assertEquals(WatchAction.TRIGGER_CLEAR, AlertTransitionPolicy.evaluate(yellowOnly, allClear))
    }

    @Test
    fun testAlertEventSerialization_allClear() {
        val event = AlertEvent(
            regionId = "669",
            threatType = ThreatType.ALL_CLEAR,
            dangerLevel = DangerLevel.GREEN,
            region = "Ірпінська територіальна громада",
            title = "Відбій тривоги",
            text = "Увага! Відбій повітряної тривоги",
            isActive = false
        )

        val json = event.toJson()
        val parsed = AlertEvent.fromJson(json)

        assertEquals("669", parsed.regionId)
        assertEquals(ThreatType.ALL_CLEAR, parsed.threatType)
        assertEquals(DangerLevel.GREEN, parsed.dangerLevel)
        assertFalse(parsed.isActive)
    }

    @Test
    fun testSelectedRegionConfigSerialization() {
        val config = SelectedRegionConfig(
            stateId = "14",
            stateName = "Київська область",
            districtId = "64",
            districtName = "Бучанський район",
            communityId = "669",
            communityName = "Ірпінська територіальна громада"
        )
        assertEquals("669", config.activeRegionId)
        assertEquals("Ірпінська територіальна громада", config.activeRegionName)
        assertEquals(listOf("14", "64", "669"), config.allSubscribedIds())

        val parsed = SelectedRegionConfig.fromJson(config.toJson())
        assertEquals(config.activeRegionId, parsed.activeRegionId)
        assertEquals(config.activeRegionName, parsed.activeRegionName)
        assertEquals(config.fullBreadcrumb, parsed.fullBreadcrumb)
        assertEquals(listOf("14", "64", "669"), parsed.allSubscribedIds())
    }

    @Test
    fun testDeepRegionPathSelectionAndParsing() {
        val rawTreeJson = """
            {
              "states": [
                {
                  "regionId": "8",
                  "regionName": "Волинська область",
                  "regionType": "State",
                  "regionChildIds": [
                    null,
                    {
                      "regionId": "40",
                      "regionName": "Луцький район",
                      "regionType": "District",
                      "regionChildIds": [
                        {
                          "regionId": "1001",
                          "regionName": "Луцька територіальна громада",
                          "regionType": "Community",
                          "regionChildIds": [
                            {
                              "regionId": "1002",
                              "regionName": "м. Луцьк",
                              "regionType": "CityOrVillage",
                              "regionChildIds": [
                                {
                                  "regionId": "1003",
                                  "regionName": "Центральний район",
                                  "regionType": "CityDistrict",
                                  "regionChildIds": []
                                }
                              ]
                            }
                          ]
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val states = RegionNode.parseStatesListOrEmpty(rawTreeJson)
        assertEquals(1, states.size)
        val state = states[0]
        val district = state.regionChildIds[0]
        val community = district.regionChildIds[0]
        val city = community.regionChildIds[0]
        val cityDistrict = city.regionChildIds[0]

        val deepConfig = SelectedRegionConfig.fromPath(listOf(state, district, community, city, cityDistrict))
        assertEquals("1003", deepConfig.activeRegionId)
        assertEquals("Центральний район", deepConfig.activeRegionName)
        assertEquals(
            "Волинська область • Луцький район • Луцька територіальна громада • м. Луцьк • Центральний район",
            deepConfig.fullBreadcrumb
        )
        assertEquals(listOf("8", "40", "1001", "1002", "1003"), deepConfig.allSubscribedIds())

        val reparsed = SelectedRegionConfig.fromJson(deepConfig.toJson())
        assertEquals("1003", reparsed.activeRegionId)
        assertEquals("Центральний район", reparsed.activeRegionName)
        assertEquals(5, reparsed.resolvedPath().size)
        assertEquals(listOf("8", "40", "1001", "1002", "1003"), reparsed.allSubscribedIds())
    }

    @Test
    fun testEmptyRegionConfigRoundTrip() {
        val empty = SelectedRegionConfig.NONE
        assertTrue(empty.isEmpty)
        assertEquals("", empty.activeRegionId)
        assertTrue(empty.allSubscribedIds().isEmpty())

        val reparsed = SelectedRegionConfig.fromJson(empty.toJson())
        assertTrue(reparsed.isEmpty)
        assertEquals("", reparsed.activeRegionId)
        assertEquals("Регіон не обрано", reparsed.activeRegionName)
        assertTrue(reparsed.allSubscribedIds().isEmpty())
    }

    @Test
    fun testLineageAlertAggregator_parentActivationPartialClearAndPollSync() {
        val lutsk = SelectedRegionConfig(
            stateId = "8",
            stateName = "Волинська область",
            districtId = "40",
            districtName = "Луцький район",
            communityId = "1095",
            communityName = "м. Луцьк та Луцька територіальна громада"
        )
        assertEquals(listOf("8", "40", "1095"), lutsk.allSubscribedIds())

        // 1. Activate on parent District "40" propagates to community "1095"
        val districtActivate = AlertEvent(
            regionId = "40",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.RED,
            region = "Луцький район",
            isActive = true,
            alarmType = "AIR",
            activeAlertLevels = listOf(ActiveAlertLevel(DangerLevel.RED, "Missile threat", "", "AIR", "40"))
        )
        val step1 = LineageAlertAggregator.applyFcmSnapshot(emptyMap(), districtActivate, lutsk)
        assertTrue(step1.aggregatedEvent.isActive)
        assertEquals(DangerLevel.RED, step1.aggregatedEvent.dangerLevel)
        assertEquals("Луцький район", step1.aggregatedEvent.region)

        // 2. Activate on State "8" (Yellow) while District "40" is Red -> overall stays Red
        val stateActivate = AlertEvent(
            regionId = "8",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.YELLOW,
            region = "Волинська область",
            isActive = true,
            alarmType = "AIR",
            activeAlertLevels = listOf(ActiveAlertLevel(DangerLevel.YELLOW, "UAV activity", "", "AIR", "8"))
        )
        val step2 = LineageAlertAggregator.applyFcmSnapshot(step1.snapshotsByRegion, stateActivate, lutsk)
        assertTrue(step2.aggregatedEvent.isActive)
        assertEquals(DangerLevel.RED, step2.aggregatedEvent.dangerLevel)
        assertEquals(2, step2.aggregatedEvent.activeAlertLevels.size)

        // 3. DEACTIVATE on District "40" -> still active (YELLOW from State "8"), no false All-Clear
        val districtClear = AlertEvent(
            regionId = "40",
            threatType = ThreatType.ALL_CLEAR,
            dangerLevel = DangerLevel.GREEN,
            region = "Луцький район",
            isActive = false,
            alarmType = "ALL_CLEAR"
        )
        val step3 = LineageAlertAggregator.applyFcmSnapshot(step2.snapshotsByRegion, districtClear, lutsk)
        assertTrue(step3.aggregatedEvent.isActive)
        assertEquals(DangerLevel.YELLOW, step3.aggregatedEvent.dangerLevel)
        assertEquals("Волинська область", step3.aggregatedEvent.region)

        // 4. DEACTIVATE on State "8" -> ALL_CLEAR
        val stateClear = districtClear.copy(regionId = "8", region = "Волинська область")
        val step4 = LineageAlertAggregator.applyFcmSnapshot(step3.snapshotsByRegion, stateClear, lutsk)
        assertFalse(step4.aggregatedEvent.isActive)
        assertEquals(ThreatType.ALL_CLEAR, step4.aggregatedEvent.threatType)

        // 5. Poll returning level tagged with parent "40" populates bucket "40", cleared by FCM DEACTIVATE on "40"
        val pollFromBackend = AlertEvent(
            regionId = "1095",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.RED,
            region = "м. Луцьк та Луцька територіальна громада",
            isActive = true,
            alarmType = "AIR",
            activeAlertLevels = listOf(ActiveAlertLevel(DangerLevel.RED, "Missile threat", "", "AIR", "40"))
        )
        val step5 = LineageAlertAggregator.replaceFromPollSnapshot(pollFromBackend, lutsk)
        assertTrue(step5.snapshotsByRegion.containsKey("40"))
        assertFalse(step5.snapshotsByRegion.containsKey("1095"))
        assertTrue(step5.aggregatedEvent.isActive)

        val step6 = LineageAlertAggregator.applyFcmSnapshot(step5.snapshotsByRegion, districtClear, lutsk)
        assertFalse(step6.aggregatedEvent.isActive)
        assertTrue(step6.snapshotsByRegion.isEmpty())
    }

    @Test
    fun testEarliestActiveCreatedAtMs_multipleLevels() {
        val event = AlertEvent(
            regionId = "14",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.RED,
            isActive = true,
            activeAlertLevels = listOf(
                ActiveAlertLevel(DangerLevel.RED, "Missile threat", "2026-09-07T12:05:00Z", "AIR"),
                ActiveAlertLevel(DangerLevel.YELLOW, "UAV activity", "2026-09-07T11:42:00Z", "AIR"),
                ActiveAlertLevel(DangerLevel.RED, "Ballistic threat", "2026-09-07T11:55:00Z", "AIR")
            )
        )
        assertEquals(Instant.parse("2026-09-07T11:42:00Z").toEpochMilli(), event.earliestActiveCreatedAtMs())
    }

    @Test
    fun testEarliestActiveCreatedAtMs_offsetAndInstant() {
        val event = AlertEvent(
            regionId = "14",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.RED,
            isActive = true,
            activeAlertLevels = listOf(
                ActiveAlertLevel(DangerLevel.RED, "Missile threat", "2026-09-07T12:05:00Z", "AIR"),
                // 13:40+02:00 == 11:40Z (earlier than 12:05Z)
                ActiveAlertLevel(DangerLevel.YELLOW, "UAV activity", "2026-09-07T13:40:00+02:00", "AIR")
            )
        )
        assertEquals(Instant.parse("2026-09-07T11:40:00Z").toEpochMilli(), event.earliestActiveCreatedAtMs())
    }

    @Test
    fun testEarliestActiveCreatedAtMs_blankOrInvalidReturnsNull() {
        val event = AlertEvent(
            regionId = "14",
            threatType = ThreatType.AIR_RAID,
            dangerLevel = DangerLevel.YELLOW,
            isActive = true,
            activeAlertLevels = listOf(
                ActiveAlertLevel(DangerLevel.YELLOW, "UAV activity", "", "AIR"),
                ActiveAlertLevel(DangerLevel.YELLOW, "UAV activity", "not-a-timestamp", "AIR")
            )
        )
        assertNull(event.earliestActiveCreatedAtMs())
    }
}
