package com.example.diagnostics

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.i18n.AppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.math.abs

enum class NetworkHealthStatus {
    UNKNOWN,
    HEALTHY,
    DEGRADED,
    DNS_ISSUE,
    OFFLINE
}

data class NetworkDiagnosticState(
    val isTesting: Boolean = false,
    val isWifiConnected: Boolean = false,
    val isCellularConnected: Boolean = false,
    val transportLabel: String = "-",
    val hasInternetCapability: Boolean = false,
    val isValidated: Boolean = false,
    val downstreamKbps: Int? = null,
    val upstreamKbps: Int? = null,
    val latencyMs: Long? = null,
    val jitterMs: Long? = null,
    val httpStatusCode: Int? = null,
    val dnsResolved: Boolean? = null,
    val dnsTimeMs: Long? = null,
    val dnsHostSample: String = "dns.google",
    val dnsIpSample: String = "-",
    val stabilityScoreLabel: String = "-",
    val status: NetworkHealthStatus = NetworkHealthStatus.UNKNOWN,
    val diagnosisSummaryBn: String = "",
    val diagnosisSummaryEn: String = "",
    val errorDetail: String = ""
) {
    fun summary(lang: AppLanguage): String =
        if (lang == AppLanguage.EN) diagnosisSummaryEn else diagnosisSummaryBn
}

object NetworkDiagnosticEngine {
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(7, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    fun readActiveNetworkSnapshot(context: Context): NetworkDiagnosticState {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkDiagnosticState(
                status = NetworkHealthStatus.OFFLINE,
                diagnosisSummaryBn = "নেটওয়ার্ক সার্ভিস পাওয়া যায়নি।",
                diagnosisSummaryEn = "ConnectivityManager service unavailable."
            )

        val activeNetwork = cm.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        if (activeNetwork == null || caps == null) {
            return NetworkDiagnosticState(
                status = NetworkHealthStatus.OFFLINE,
                transportLabel = "Offline",
                diagnosisSummaryBn = "কোনো সক্রিয় Wi-Fi বা মোবাইল ডেটা সংযোগ নেই (অফলাইন)।",
                diagnosisSummaryEn = "No active Wi-Fi or cellular connection detected (Offline)."
            )
        }

        val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val cell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val transport = buildList {
            if (wifi) add("Wi-Fi")
            if (cell) add("Cellular")
            if (ethernet) add("Ethernet")
            if (isEmpty()) add("Other")
        }.joinToString(" + ")

        val hasNet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val down = caps.linkDownstreamBandwidthKbps.takeIf { it > 0 }
        val up = caps.linkUpstreamBandwidthKbps.takeIf { it > 0 }

        return NetworkDiagnosticState(
            isWifiConnected = wifi,
            isCellularConnected = cell,
            transportLabel = transport,
            hasInternetCapability = hasNet,
            isValidated = validated,
            downstreamKbps = down,
            upstreamKbps = up,
            status = if (!hasNet) NetworkHealthStatus.OFFLINE else NetworkHealthStatus.UNKNOWN
        )
    }

    suspend fun runFullNetworkDiagnosis(
        context: Context,
        probeUrl: String
    ): NetworkDiagnosticState = withContext(Dispatchers.IO) {
        val base = readActiveNetworkSnapshot(context)
        if (!base.hasInternetCapability && base.status == NetworkHealthStatus.OFFLINE) {
            return@withContext base.copy(
                dnsResolved = false,
                stabilityScoreLabel = "Offline",
                diagnosisSummaryBn = "ডিভাইসটি অফলাইন। অনুগ্রহ করে Wi-Fi বা মোবাইল ডেটা চালু করুন।",
                diagnosisSummaryEn = "Device is offline. Enable Wi-Fi or mobile data.",
                errorDetail = "No active network transport"
            )
        }

        val dnsResult = testDnsResolution()
        val latencies = mutableListOf<Long>()
        var lastCode: Int? = null
        var lastErr = ""

        val safeUrl = probeUrl.trim().takeIf {
            it.startsWith("https://") || it.startsWith("http://")
        } ?: "https://www.gstatic.com/generate_204"

        repeat(3) {
            val startNs = System.nanoTime()
            try {
                val request = Request.Builder().url(safeUrl).get().build()
                httpClient.newCall(request).execute().use { resp ->
                    lastCode = resp.code
                    val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    latencies.add(elapsedMs)
                }
            } catch (e: Exception) {
                lastErr = e.localizedMessage ?: e.javaClass.simpleName
            }
        }

        val avgLatency = if (latencies.isNotEmpty()) latencies.average().toLong() else null
        val jitter = if (latencies.size >= 2) {
            val diffs = latencies.zipWithNext { a, b -> abs(a - b) }
            diffs.average().toLong()
        } else {
            null
        }

        val stability = when {
            latencies.isEmpty() -> "Unreachable (0/3)"
            latencies.size < 3 -> "Unstable (${latencies.size}/3)"
            (jitter ?: 0L) > 120L || (avgLatency ?: 0L) > 600L -> "Moderate / High Jitter"
            else -> "Stable (${latencies.size}/3)"
        }

        val (status, bnMsg, enMsg) = when {
            !base.isWifiConnected && !base.isCellularConnected && latencies.isEmpty() -> Triple(
                NetworkHealthStatus.OFFLINE,
                "ডিভাইসে কোনো সক্রিয় ইন্টারনেট সংযোগ নেই।",
                "No active internet connection detected."
            )
            dnsResult.first == false && latencies.isEmpty() -> Triple(
                NetworkHealthStatus.DNS_ISSUE,
                "DNS রেজোলিউশন ব্যর্থ হয়েছে। রাউটার DNS বা প্রাইভেট DNS সেটিংস পরীক্ষা করুন।",
                "DNS resolution failed. Check router DNS or Android Private DNS settings."
            )
            latencies.isEmpty() -> Triple(
                NetworkHealthStatus.OFFLINE,
                "নেটওয়ার্ক প্রোব ব্যর্থ হয়েছে ($lastErr)। ক্যাপটিভ পোর্টাল লগইন বা ফায়ারওয়াল থাকতে পারে।",
                "HTTP connectivity probe failed ($lastErr). Check captive portal or firewall."
            )
            (avgLatency ?: 0L) > 500L || latencies.size < 3 -> Triple(
                NetworkHealthStatus.DEGRADED,
                "ইন্টারনেট সংযুক্ত আছে তবে ল্যাটেন্সি বেশি (${avgLatency ?: 0}ms) বা সংযোগ অস্থির।",
                "Internet is reachable but latency is high (${avgLatency ?: 0}ms) or unstable."
            )
            else -> Triple(
                NetworkHealthStatus.HEALTHY,
                "নেটওয়ার্ক ও DNS সংযোগ স্বাভাবিক আছে (গড় ল্যাটেন্সি ${avgLatency}ms)।",
                "Network and DNS connectivity are healthy (avg latency ${avgLatency}ms)."
            )
        }

        base.copy(
            latencyMs = avgLatency,
            jitterMs = jitter,
            httpStatusCode = lastCode,
            dnsResolved = dnsResult.first,
            dnsTimeMs = dnsResult.second,
            dnsIpSample = dnsResult.third,
            stabilityScoreLabel = stability,
            status = status,
            diagnosisSummaryBn = bnMsg,
            diagnosisSummaryEn = enMsg,
            errorDetail = lastErr
        )
    }

    suspend fun testDnsResolution(host: String = "dns.google"): Triple<Boolean, Long?, String> =
        withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            try {
                val addresses = InetAddress.getAllByName(host)
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                val ip = addresses.firstOrNull()?.hostAddress ?: "-"
                Triple(true, elapsedMs, ip)
            } catch (e: Exception) {
                Triple(false, null, e.localizedMessage ?: "DNS lookup failed")
            }
        }
}
