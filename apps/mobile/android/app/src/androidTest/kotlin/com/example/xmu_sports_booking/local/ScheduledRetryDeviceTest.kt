package com.example.xmu_sports_booking.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.xmu_sports_booking.capture.SportsProtocol
import java.net.SocketTimeoutException
import java.util.TreeMap
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

/** Synthetic identity, in-memory database and isolated preferences. Never uses TokenVault or HTTP. */
@RunWith(AndroidJUnit4::class)
class ScheduledRetryDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefsName = "isolated_reconciliation_test_retry_" + UUID.randomUUID()
    private lateinit var db: LocalDatabase
    private lateinit var engine: LocalEngine
    private var opens = 0
    private var factoryCalls = 0
    private var rejectSessionAt = 0
    private var baselineFailures = 0
    private var inventoryFailures = 0
    private var fullInventoryReads = 0
    private var preparationFailures = 0
    private var lookupFailures = 0
    private var reads = 0
    private var submits = 0
    private var created = false
    private var loseSubmitResponse = false
    private var foreign = false
    private var onTimeout: (() -> Unit)? = null
    private val day = "2026-11-14"
    private fun target() = JSONObject("{stadium_id:16,venue_id:14,category_id:8,stadium_name:'Synthetic Gym',project_name:'Fitness'}")
        .put("date", day).put("owner_digest", "synthetic-owner")
        .put("ranges", JSONArray().put("16:30-18:00"))
        .put("max_attempts", 10)
    private fun record(): JSONObject {
        val f = TreeMap(mapOf("timestamp" to "1793588880", "nonce" to "123456", "course_id" to "0",
            "uid" to "4242", "card_id" to "12345678", "login_type" to "4", "type" to "1",
            "school_id" to "1", "student_num" to "12345678", "user_type" to "2", "token" to "synthetic"))
        f["sign"] = SportsProtocol.sign(f)
        return JSONObject().put("fields", JSONObject(f))
    }
    private fun timeout(): Nothing { onTimeout?.invoke(); throw SocketTimeoutException("synthetic") }
    private val wire = SchoolSession.Wire { route, _, _, _, _ ->
        val result = SchoolSession.Reply(JSONObject().put("status", 1).put("data", JSONObject()))
        when {
            route.endsWith("checklogin") -> { opens++; result.session = "synthetic-session" }
            route.endsWith("mySubscribe") -> {
                reads++
                if ((!created && baselineFailures-- > 0) || (created && lookupFailures-- > 0)) timeout()
                result.json.put("data", JSONArray().apply {
                    if (created || foreign) put(target().put("uid", if (foreign) "another-owner" else "4242")
                        .put("order_id","synthetic-order").put("audit_status_text","已预约")
                        .put("detail", JSONArray().put(JSONObject().put("date",day).put("interval_time","16:30-18:00")
                            .put("area_id","67").put("area_name","A").put("status",1))))
                })
            }
            route.endsWith("getStadiumDetails") -> result.json.put("data", JSONObject("{name:'Synthetic Gym',user_range:0,venue:[{category_id:8,name:'Fitness',list:[{venue_id:14}]}]}"))
            route.endsWith("getInterval") -> {
                if (inventoryFailures-- > 0) timeout()
                val used = if (fullInventoryReads-- > 0) 10 else 9
                result.json.put("data", JSONObject("{is_can_choose:1,personal_num:10,time_slot_list:[{date:'$day',week:6,week_name:'Saturday',time_range:'16:30-18:00',slots:[{date:'$day',status:'available',selected:$used,price:0,area_name:'A',column_id:67,interval_id:81}]}]}"))
            }
            route.endsWith("chooseVerify") -> { if (preparationFailures-- > 0) timeout() }
            route.endsWith("getVenueConfig") -> result.json.put("data", JSONObject("{info:{isCanAppoint:true,needRemark:0,verify_phone:0}}"))
            route.endsWith("captcha") -> result.image = ByteArray(32)
            route.endsWith("addOrder") -> {
                submits++; created = true
                if (loseSubmitResponse) timeout()
            }
            else -> error("UNEXPECTED_ROUTE")
        }
        result
    }
    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, LocalDatabase::class.java).allowMainThreadQueries().build()
        engine = LocalEngine(context, db, {
            factoryCalls++
            if (factoryCalls == rejectSessionAt) error("READ_CHECK_ORDERS_REJECTED")
            SchoolSession(record(), wire)
        }, { "ABCD" }, "synthetic-owner", prefsName)
        context.getSharedPreferences(prefsName, 0).edit().putBoolean("real_execution", true).commit()
        db.store().savePlan(LocalDatabase.Plan().apply {
            id="plan"; enabled=true; json=JSONObject().put("repeat","ONCE").put("date",day).toString()
        })
        db.store().addTask(LocalDatabase.Task().apply {
            id="task"; planId="plan"; date=day; target=target().toString()
            runAt=System.currentTimeMillis()-1000; prepareAt=0; deadline=System.currentTimeMillis()+120000
        })
    }
    @After fun cleanup() { db.close(); context.deleteSharedPreferences(prefsName) }
    private fun task() = db.store().task("task")
    private fun attempts() = JSONObject(task().receipt).getJSONObject("retry").getInt("attempts")

    @Test fun baselineTimeoutTwiceThenSuccessSubmitsOnce() {
        baselineFailures=2; engine.execute("task")
        assertEquals("SUCCEEDED",task().state); assertEquals(3,attempts()); assertEquals(1,submits)
        engine.execute("task"); assertEquals(1,submits)
    }
    @Test fun tenTimeoutsExhaustBudgetAndRetireSinglePlan() {
        baselineFailures=100; engine.execute("task")
        assertEquals(10,reads); assertEquals(10,opens); assertEquals(10,attempts())
        assertEquals("FAILED",task().state); assertTrue(task().reason.contains("10/10"))
        assertFalse(db.store().plan("plan").enabled); assertEquals(0,submits)
    }
    @Test fun recoveryPreservesEightUsedAttempts() {
        val claim=JSONObject().put("retry",JSONObject().put("attempts",8)).toString()
        db.store().claim("task",System.currentTimeMillis(),claim)
        db.store().recover(System.currentTimeMillis())
        baselineFailures=100; engine.execute("task")
        assertEquals(2,reads); assertEquals(10,attempts()); assertEquals("FAILED",task().state)
    }
    @Test fun recoveryWithAllTenAttemptsDoesNotConnectAgain() {
        val claim=JSONObject().put("retry",JSONObject().put("attempts",10)).toString()
        db.store().claim("task",System.currentTimeMillis(),claim)
        db.store().recover(System.currentTimeMillis()); engine.execute("task")
        assertEquals(0,opens); assertEquals("FAILED",task().state)
    }
    @Test fun ownershipFailureStopsWithoutRetryOrSubmission() {
        foreign=true; engine.execute("task")
        assertEquals("FAILED",task().state); assertEquals(1,opens); assertEquals(0,submits)
    }
    @Test fun pauseAfterTimeoutStopsBeforeAnotherRequest() {
        baselineFailures=100; onTimeout={ engine.setExecution(false) }; engine.execute("task")
        assertEquals("CANCELLED",task().state); assertEquals(1,reads); assertEquals(0,submits)
    }
    @Test fun deadlineStopsRetriesBeforeTenAttempts() {
        db.openHelper.writableDatabase.execSQL("UPDATE tasks SET deadline=?", arrayOf(System.currentTimeMillis()+300))
        baselineFailures=100; onTimeout={ Thread.sleep(350) }; engine.execute("task")
        assertEquals("EXPIRED",task().state); assertEquals(1,reads); assertEquals(0,submits)
    }
    @Test fun inventoryAndPreparationTimeoutsRestartFreshUnsentSessions() {
        inventoryFailures=1; preparationFailures=1; engine.execute("task")
        assertEquals("SUCCEEDED",task().state); assertEquals(3,attempts()); assertEquals(1,submits)
    }
    @Test fun lostSubmitResponseAndTwoLookupTimeoutsNeverResubmit() {
        loseSubmitResponse=true; lookupFailures=2; engine.execute("task")
        assertEquals("SUCCEEDED",task().state); assertEquals(1,submits); assertEquals(1,attempts())
        assertEquals(4,reads) // One baseline, two failed lookups, one confirmed order.
    }
    @Test fun fullThenAvailableSkipsRepeatedBaselineButChecksAgainBeforeSubmitting() {
        fullInventoryReads=2; engine.execute("task")
        assertEquals("SUCCEEDED",task().state); assertEquals(3,attempts()); assertEquals(1,submits)
        assertEquals(3,reads) // Initial baseline, fresh baseline on vacancy, result lookup.
        assertEquals(2,JSONObject(task().receipt).getJSONObject("retry").getJSONArray("failures").length())
    }
    @Test fun continuouslyFullSlotDoesNotReadAllOrdersTenTimes() {
        fullInventoryReads=100; engine.execute("task")
        assertEquals("FAILED",task().state); assertEquals(10,attempts()); assertEquals(0,submits)
        assertEquals(1,reads)
    }
    @Test fun twoTimeoutsThenNewSessionRejectionStillRetriesAndSucceeds() {
        baselineFailures=2; rejectSessionAt=3; engine.execute("task")
        assertEquals("SUCCEEDED",task().state); assertEquals(4,attempts()); assertEquals(1,submits)
        val history = JSONObject(task().receipt).getJSONObject("retry").getJSONArray("failures")
        assertEquals(3,history.length())
        assertEquals("READ_CHECK_ORDERS_REJECTED",history.getJSONObject(2).getString("code"))
    }
}
