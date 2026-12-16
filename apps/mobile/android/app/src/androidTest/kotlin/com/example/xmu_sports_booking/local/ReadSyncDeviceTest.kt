package com.example.xmu_sports_booking.local

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.xmu_sports_booking.capture.SportsProtocol
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.TreeMap
import java.util.concurrent.atomic.AtomicInteger

/** Synthetic protocol tests; the explicit opt-in probe performs reads only. */
@RunWith(AndroidJUnit4::class)
class ReadSyncDeviceTest {
    @Test fun optInFreshBookingSessionReadProbe() {
        if (InstrumentationRegistry.getArguments().getString("R79FreshReads") != "true") return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        repeat(2) {
            SchoolSession.open(context).use { session ->
                val rows = session.orders(false)
                InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                    putString("fresh_session_result", "OWNER_VERIFIED_READ_OK")
                    putInt("orders_count",rows.length())
                })
            }
        }
    }
    private fun reader(wire: SchoolSession.Wire) = session(true, wire)

    private fun session(readOnly: Boolean, wire: SchoolSession.Wire): SchoolSession {
        val fields = TreeMap(mapOf("timestamp" to "1793588880", "nonce" to "123456",
            "course_id" to "0", "uid" to "4242", "card_id" to "12345678", "login_type" to "4",
            "type" to "1", "school_id" to "1", "student_num" to "12345678", "user_type" to "2", "token" to "synthetic-test-token"))
        fields["sign"] = SportsProtocol.sign(fields)
        val constructor = SchoolSession::class.java.getDeclaredConstructor(JSONObject::class.java,
            SchoolSession.Wire::class.java, String::class.java, JSONArray::class.java, Boolean::class.javaPrimitiveType)
        constructor.isAccessible = true
        val session = constructor.newInstance(JSONObject().put("fields", JSONObject(fields)), wire, "synthetic-session", null, true)
        SchoolSession::class.java.getDeclaredField("readOnly").apply { isAccessible = true }.setBoolean(session, readOnly)
        return session
    }
    private fun reply(data: Any) = SchoolSession.Reply(JSONObject().put("status", 1).put("data", data))
    private fun order(id: String) = JSONObject().put("uid", "4242").put("order_id", id)
        .put("stadium_name", "Synthetic Pool").put("project_name", "Swimming")

    @Test fun cancellationChecksOwnershipAndStatusAndConfirmsAfterLostResponse() {
        var status = 1
        var writes = 0
        val wire = SchoolSession.Wire { route, values, _, referer, _ ->
            when (route.substringAfterLast('/')) {
                "mySubscribe" -> reply(JSONArray().put(order("owned")))
                "orderDetails" -> reply(order("owned").put("audit_status", status))
                "cancelOrder" -> {
                    assertEquals(mapOf("order_id" to "owned", "school_id" to "1", "order_num" to ""), values)
                    assertTrue(referer.endsWith("id=owned&uid=4242") || referer.endsWith("uid=4242&id=owned"))
                    writes++
                    status = 3
                    throw java.net.SocketTimeoutException()
                }
                else -> error("UNEXPECTED_ROUTE")
            }
        }
        reader(wire).use {
            try { it.cancelOrder("owned") {}; fail("read session must not cancel") }
            catch (e: Exception) { assertEquals("READ_ROUTE_REFUSED", e.message) }
        }
        session(false, wire).use {
            try { it.cancelOrder("missing") {}; fail("unlisted order must not cancel") }
            catch (e: Exception) { assertEquals("ORDER_NOT_FOUND", e.message) }
            it.cancelOrder("owned") {}
            it.cancelOrder("owned") { fail("already cancelled must not send") }
            assertEquals(1, writes)
        }
    }

    @Test fun cancellationWithoutConfirmedFinalStatusIsNotRepeated() {
        var writes = 0
        session(false) { route, _, _, _, _ ->
            when (route.substringAfterLast('/')) {
                "mySubscribe" -> reply(JSONArray().put(order("owned")))
                "orderDetails" -> reply(order("owned").put("audit_status", 1))
                "cancelOrder" -> { writes++; reply(JSONArray()) }
                else -> error("UNEXPECTED_ROUTE")
            }
        }.use {
            try { it.cancelOrder("owned") {}; fail("school final state was not confirmed") }
            catch (e: Exception) { assertEquals("ORDER_CANCELLATION_UNCONFIRMED", e.message) }
            assertEquals(1, writes)
        }
    }

    @Test fun qrReusesRecentDetailsOnlyAfterRefreshingActiveOrderStatus() {
        val lists = AtomicInteger(); val details = AtomicInteger()
        var cancelled = false
        reader { route, _, _, _, _ ->
            if (route.endsWith("mySubscribe")) {
                lists.incrementAndGet()
                reply(JSONArray().put(order("owned").put("audit_status_text", if (cancelled) "已取消" else "已预约")))
            } else {
                check(route.endsWith("orderDetails")); details.incrementAndGet()
                reply(order("owned").put("qrcode", "synthetic-code").put("details", JSONArray().put(
                    JSONObject().put("status",1).put("details_id","123").put("date","2026-11-14")
                        .put("interval_time","12:00-14:00"))))
            }
        }.use { session ->
            session.displayOrderPage(1)
            session.orderTimes(listOf("owned"))
            assertEquals(1, details.get())
            assertEquals(1, session.orderEntryPass("owned").getJSONArray("passes").length())
            assertEquals(2, lists.get()); assertEquals(1, details.get())
            cancelled = true
            try { session.orderEntryPass("owned"); fail("cancelled order must invalidate the memo") }
            catch (e: Exception) { assertEquals("ENTRY_PASS_UNAVAILABLE", e.message) }
            assertEquals(3, lists.get()); assertEquals(1, details.get())
        }
    }

    @Test fun concurrentTimeAndQrReadsShareOneOrderDetailRequest() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val count = AtomicInteger()
        reader { route, _, _, _, _ ->
            if (route.endsWith("mySubscribe")) reply(JSONArray().put(order("owned")))
            else {
                count.incrementAndGet(); entered.countDown()
                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                reply(order("owned").put("qrcode","synthetic-code").put("details",JSONArray().put(
                    JSONObject().put("status",1).put("details_id","123").put("date","2026-11-14")
                        .put("interval_time","12:00-14:00"))))
            }
        }.use { session ->
            session.displayOrderPage(1)
            val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
            try {
                val times = pool.submit<JSONArray> { session.orderTimes(listOf("owned")) }
                assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                val qrThread = java.util.concurrent.atomic.AtomicReference<Thread>()
                val qr = pool.submit<JSONObject> {
                    qrThread.set(Thread.currentThread())
                    session.orderEntryPass("owned")
                }
                fun qrIsWaitingForDetail(): Boolean {
                    val thread = qrThread.get() ?: return false
                    if (thread.state != Thread.State.WAITING) return false
                    val stack = thread.stackTrace
                    return stack.any { it.className == "java.util.concurrent.FutureTask" && it.methodName == "get" } &&
                        stack.any { it.className == SchoolSession::class.java.name && it.methodName == "readOrderDetail" }
                }
                val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
                while (!qrIsWaitingForDetail() && System.nanoTime() < deadline) Thread.sleep(10)
                assertTrue("QR read should join the in-flight detail request", qrIsWaitingForDetail())
                release.countDown()
                assertEquals(1, times.get(5, java.util.concurrent.TimeUnit.SECONDS).length())
                assertEquals(1, qr.get(5, java.util.concurrent.TimeUnit.SECONDS).getJSONArray("passes").length())
                assertEquals(1, count.get())
            } finally { release.countDown(); pool.shutdownNow() }
        }
    }

    @Test fun parallelPagesKeepEveryOrderAndIgnoreAnUnneededPageFailure() {
        reader { route, values, _, _, _ ->
            check(route.endsWith("mySubscribe"))
            val page = values["p"]!!.toInt()
            if (page == 3) throw java.io.IOException("synthetic unused page")
            val rows = JSONArray()
            repeat(if (page == 1) 10 else 1) { rows.put(order("${page}_$it")) }
            reply(rows)
        }.use { session ->
            val orders = session.orders(false)
            assertEquals(11, orders.length())
            assertEquals("2_0", orders.getJSONObject(10).getString("order_id"))
        }
    }
    @Test fun cachedOwnershipAvoidsAnotherListScanButCancelledDetailCannotShowQr() {
        val lists = AtomicInteger()
        reader { route, _, _, _, _ ->
            if (route.endsWith("mySubscribe")) { lists.incrementAndGet(); reply(JSONArray().put(order("owned"))) }
            else {
                check(route.endsWith("orderDetails"))
                reply(order("owned").put("qrcode", "synthetic-code").put("details", JSONArray().put(
                    JSONObject().put("status", 3).put("date", "2026-11-13").put("interval_time", "12:00-14:00"))))
            }
        }.use { session ->
            session.orders(false)
            val before = lists.get()
            try { session.orderEntryPass("owned"); fail("cancelled code must be refused") }
            catch (e: Exception) { assertEquals("ENTRY_PASS_UNAVAILABLE", e.message) }
            assertEquals(before, lists.get())
            session.forkReadOnly().use { fork ->
                try { fork.read("/index/Stadium/addOrder", emptyMap()); fail("write refused") }
                catch (e: Exception) { assertEquals("READ_ROUTE_REFUSED", e.message) }
            }
        }
    }
    @Test fun metadataIsSharedButEachInventoryReadRemainsLive() {
        val details = AtomicInteger(); val intervals = AtomicInteger()
        val target = JSONObject().put("stadium_id", "12").put("venue_id", "10").put("category_id", "6")
            .put("stadium_name", "Synthetic Pool").put("project_name", "Swimming").put("date", "2026-11-13")
        reader { route, _, _, _, _ ->
            if (route.endsWith("getStadiumDetails")) {
                details.incrementAndGet()
                reply(JSONObject().put("name", "Synthetic Pool").put("venue", JSONArray().put(JSONObject()
                    .put("name", "Swimming").put("category_id", "6").put("list", JSONArray().put(JSONObject().put("venue_id", "10"))))))
            } else { check(route.endsWith("getInterval")); reply(JSONObject().put("revision", intervals.incrementAndGet())) }
        }.use { session ->
            assertEquals(1, session.inventoryForQuery(target).getInt("revision"))
            session.forkReadOnly().use { assertEquals(2, it.inventoryForQuery(target).getInt("revision")) }
            assertEquals(1, details.get()); assertEquals(2, intervals.get())
        }
    }
    @Test fun appointmentTimesIncludeCancelledRowsAndOnlyExportDateAndRange() {
        reader { route, values, _, _, _ ->
            if (route.endsWith("mySubscribe")) reply(JSONArray().put(order("owned")))
            else {
                check(route.endsWith("orderDetails") && values["order_id"] == "owned")
                val time = JSONObject().put("date", "2026-11-14").put("interval_time", "18:30-21:00").put("status", 3)
                reply(order("owned").put("qrcode", "must-not-be-exported").put("details", JSONArray().put(time).put(time)))
            }
        }.use { session ->
            val times = session.orderTimes(listOf("owned")).getJSONObject(0).getJSONArray("booking_times")
            assertEquals(1, times.length())
            assertEquals("2026-11-14", times.getJSONObject(0).getString("date"))
            assertEquals(2, times.getJSONObject(0).length())
        }
    }
    @Test fun displayOrdersFetchOnlyTheRequestedPageAndKeepOwnershipChecks() {
        val requests = AtomicInteger()
        reader { route, values, _, _, _ ->
            check(route.endsWith("mySubscribe")); requests.incrementAndGet()
            val page = values["p"]!!.toInt()
            reply(JSONArray().apply { repeat(if (page == 1) 10 else 3) { put(order("$page-$it")) } })
        }.use { session ->
            assertEquals(10, session.displayOrderPage(1).length()); assertEquals(1, requests.get())
            assertEquals(3, session.displayOrderPage(2).length()); assertEquals(2, requests.get())
        }
        reader { _, _, _, _, _ -> reply(JSONArray().put(order("foreign").put("uid","other"))) }.use {
            try { it.displayOrderPage(1); fail("foreign page must be refused") }
            catch (e: Exception) { assertEquals("OWNER_MISMATCH", e.message) }
        }
    }
    @Test fun changingVenueMetadataRepreparesTheServerContextBeforeInventory() {
        val current = java.util.concurrent.atomic.AtomicReference("")
        val metadataReads = AtomicInteger()
        val target = JSONObject().put("stadium_id","12").put("venue_id","10").put("category_id","6")
            .put("stadium_name","Pool A").put("project_name","Swimming").put("date","2026-11-14")
        reader { route, values, _, _, _ ->
            if (route.endsWith("getStadiumDetails")) {
                val id = values["id"]!!; current.set(id); metadataReads.incrementAndGet()
                reply(JSONObject().put("name", if (id == "12") "Pool A" else "Pool B")
                    .put("venue", JSONArray().put(JSONObject().put("name","Swimming").put("category_id","6")
                        .put("list",JSONArray().put(JSONObject().put("venue_id","10"))))))
            } else {
                check(route.endsWith("getInterval"))
                assertEquals(values["stadium_id"], current.get())
                reply(JSONObject().put("is_can_choose",1))
            }
        }.use { session ->
            session.inventoryForQuery(target)
            session.forkReadOnly().use { it.stadiumDetails("13") }
            session.inventoryForQuery(target)
            assertEquals(3, metadataReads.get())
            session.inventoryForQuery(target)
            assertEquals(3, metadataReads.get()) // Consecutive same-venue queries reuse preparation only.
        }
    }
    @Test fun appointmentTimesRejectAnotherOwnersDetails() {
        reader { route, _, _, _, _ ->
            if (route.endsWith("mySubscribe")) reply(JSONArray().put(order("owned")))
            else reply(order("owned").put("uid", "another-owner").put("details", JSONArray()))
        }.use { session ->
            try { session.orderTimes(listOf("owned")); fail("foreign time data must be rejected") }
            catch (e: Exception) { assertEquals("OWNER_MISMATCH", e.message) }
        }
    }
    @Test fun oneUnavailableOrderDoesNotDiscardOtherAppointmentTimes() {
        reader { route, values, _, _, _ ->
            if (route.endsWith("mySubscribe")) reply(JSONArray().put(order("good")).put(order("unavailable")))
            else {
                if (values["order_id"] == "unavailable") throw java.net.SocketTimeoutException()
                reply(order("good").put("details", JSONArray().put(JSONObject()
                    .put("date", "2026-11-14").put("interval_time", "12:00-14:00"))))
            }
        }.use { session ->
            val result = session.orderTimes(listOf("good", "unavailable"))
            assertEquals(1, result.getJSONObject(0).getJSONArray("booking_times").length())
            assertEquals("ORDER_TIME_UNAVAILABLE", result.getJSONObject(1).getString("time_error"))
            assertFalse(result.getJSONObject(1).has("booking_times"))
        }
    }
    @Test fun optInReadTimingProbe() {
        if (InstrumentationRegistry.getArguments().getString("R67ReadProbe") != "true") return
        val engine = LocalEngine.get(InstrumentationRegistry.getInstrumentation().targetContext)
        engine.initialize()
        fun <T> timed(label: String, block: () -> T): T {
            val start = android.os.SystemClock.elapsedRealtime()
            val before = SchoolSession.readMetrics()
            return block().also {
                InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                    putString("operation", label); putLong("elapsed_ms", android.os.SystemClock.elapsedRealtime() - start)
                    val after = SchoolSession.readMetrics()
                    val delta = JSONObject()
                    after.keys().forEach { key ->
                        val count = after.getJSONObject(key).getLong("calls") - (before.optJSONObject(key)?.optLong("calls") ?: 0)
                        if (count > 0) delta.put(key, JSONObject().put("calls", count)
                            .put("ms", after.getJSONObject(key).getLong("ms") - (before.optJSONObject(key)?.optLong("ms") ?: 0)))
                    }
                    putString("read_requests", delta.toString())
                })
            }
        }
        val venues = timed("catalog") { engine.syncCatalog() }
        if (venues.length() > 0) timed("availability") { engine.availability(venues.getJSONObject(0)) }
        val orders = timed("orders") { engine.syncOrders() }
        assertTrue(orders.length() <= 10 || !engine.home().optBoolean("orders_has_more"))
        if (orders.length() > 0) {
            val ids = (0 until minOf(2, orders.length())).map { orders.getJSONObject(it).getString("order_id") }
            val times = timed("first_order_times") { engine.orderTimes(ids) }
            assertEquals(ids.size, times.length())
            assertTrue((0 until times.length()).any { (times.getJSONObject(it).optJSONArray("booking_times")?.length() ?: 0) > 0 })
        }
        if (engine.home().optBoolean("orders_has_more")) {
            val next = timed("next_order_page") { engine.loadMoreOrders() }
            assertTrue(next.length() > orders.length())
        }
        // Never create, pay for or cancel any order. Read just one existing entry credential if available.
        for (i in 0 until orders.length()) {
            val row = orders.getJSONObject(i)
            if (row.optString("audit_status_text") == "已预约") {
                try { timed("entry_pass") { engine.orderEntryPass(row.getString("order_id")) } }
                catch (e: Exception) { println("R67_TIMING entry_pass_unavailable ${e.javaClass.simpleName}") }
                break
            }
        }
        timed("vault_read_5") {
            repeat(5) { com.example.xmu_sports_booking.capture.TokenVault(InstrumentationRegistry.getInstrumentation().targetContext).loadSecret("sealed") }
        }
        timed("catalog_warm") { engine.syncCatalog() }
    }
    @Test fun optInNonStadiumContextProbe() {
        if (InstrumentationRegistry.getArguments().getString("R75OrderContextProbe") != "true") return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val target = LocalEngine.get(context).home().getJSONArray("venues").getJSONObject(0)
        SchoolSession.openReadOnly(context).use { session ->
            val holder = SchoolSession::class.java.getDeclaredField("readContext").apply { isAccessible = true }.get(session)
            val lock = holder.javaClass.getDeclaredField("lock").apply { isAccessible = true }.get(holder) as java.util.concurrent.locks.Lock
            lock.lock()
            try {
                val inventory = session.inventoryForQuery(target)
                val resolved = inventory.optJSONObject("resolved_target") ?: target
                val details = session.stadiumDetails(target.getString("stadium_id"))
                val params = SchoolSession.targetFields(resolved)
                params["user_range"] = details.opt("user_range")?.toString() ?: "[7]"
                fun check(label: String) {
                    session.read("/stadium/interval/getInterval", params)
                    InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("non_stadium_context", "$label: OK") })
                }
                val orders = session.displayOrderPage(1); check("after_order_list")
                val row = (0 until orders.length()).map { orders.getJSONObject(it) }
                    .firstOrNull { it.optString("stadium_name") != target.optString("stadium_name") } ?: orders.getJSONObject(0)
                session.read("/index/stadium/orderDetails", mapOf("order_id" to row.getString("order_id"), "order_num" to ""))
                check("after_order_details")
                session.stadiumList(); check("after_catalog_list")
            } finally { lock.unlock() }
        }
    }
    @Test fun optInCatalogMigrationWarmUp() {
        if (InstrumentationRegistry.getArguments().getString("R75WarmUp") != "true") return
        val engine = LocalEngine.get(InstrumentationRegistry.getInstrumentation().targetContext)
        val start = android.os.SystemClock.elapsedRealtime()
        engine.syncCatalog()
        val visible = android.os.SystemClock.elapsedRealtime() - start
        while (engine.home().optBoolean("catalog_refreshing") && android.os.SystemClock.elapsedRealtime() - start < 60000)
            Thread.sleep(250)
        assertFalse(engine.home().optBoolean("catalog_refreshing"))
        val venues = engine.home().getJSONArray("venues")
        val verified = (0 until venues.length()).count { venues.getJSONObject(it).optLong("_catalog_verified_at", 0) > 0 }
        assertTrue(verified > 0)
        InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
            putLong("directory_visible_ms", visible)
            putLong("metadata_finished_ms", android.os.SystemClock.elapsedRealtime() - start)
            putInt("verified_venues", verified)
        })
    }
    @Test fun optInVenueReadContextProbe() {
        if (InstrumentationRegistry.getArguments().getString("R75ContextProbe") != "true") return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val venues = LocalEngine.get(context).home().getJSONArray("venues")
        val first = venues.getJSONObject(0)
        val other = (1 until venues.length()).map { venues.getJSONObject(it) }
            .first { it.getString("stadium_id") != first.getString("stadium_id") }
        SchoolSession.openReadOnly(context).use { session ->
            fun query(label: String) {
                val result = try { session.inventoryForQuery(first); "OK" }
                catch (e: SchoolSession.RejectedException) { e.description() }
                InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                    putString("context_probe", "$label: $result")
                })
                assertEquals("OK", result)
            }
            session.stadiumDetails(first.getString("stadium_id")); query("initial")
            session.refreshReadStadiumDetails(other.getString("stadium_id")); query("after_other_venue")
            val field = SchoolSession::class.java.getDeclaredField("stadiumDetailsCache").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") val cache = field.get(session) as MutableMap<String, JSONObject>
            cache.remove(first.getString("stadium_id")); query("after_fresh_details")
        }
    }
    @Test fun optInCancelledOrderSchemaProbe() {
        if (InstrumentationRegistry.getArguments().getString("R74SchemaProbe") != "true") return
        SchoolSession.openReadOnly(InstrumentationRegistry.getInstrumentation().targetContext).use { session ->
            val orders = session.orders(false)
            for (i in 0 until orders.length()) {
                val row = orders.getJSONObject(i)
                if (row.optString("audit_status_text") != "已取消") continue
                val detail = session.read("/index/stadium/orderDetails", mapOf("order_id" to row.getString("order_id"), "order_num" to "")).getJSONObject("data")
                val schema = JSONObject()
                detail.keys().forEach { key ->
                    val value = detail.opt(key)
                    schema.put(key, if (value is JSONArray) JSONObject().put("length", value.length())
                        .put("first_keys", if (value.optJSONObject(0) != null) JSONArray(value.getJSONObject(0).keys().asSequence().toList()) else JSONArray())
                        else value?.javaClass?.simpleName ?: "null")
                }
                InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply { putString("cancelled_order_schema", schema.toString()) })
                break
            }
        }
    }
}
