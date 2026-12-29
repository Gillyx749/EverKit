package app.everkit.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiManager
import app.everkit.core.Subnet
import app.everkit.core.wifiChannel

/** What Android says about the connection in use. Reading it sends nothing. */
data class Connection(val facts: List<Pair<String, String>>, val nameServer: String?, val broadcast: String?) {
    companion object {
        /** Null when the phone is not connected. */
        @Suppress("DEPRECATION") // The replacement for connectionInfo needs Android 12, and a listener.
        fun now(c: Context): Connection? {
            val m = c.getSystemService(ConnectivityManager::class.java); val net = m.activeNetwork ?: return null; val can = m.getNetworkCapabilities(net) ?: return null; val link = m.getLinkProperties(net) ?: return null
            fun has(t: Int) = can.hasTransport(t)
            val wifi = has(NetworkCapabilities.TRANSPORT_WIFI)
            val kind = listOfNotNull("Wi-Fi".takeIf { wifi }, "Mobile data".takeIf { has(NetworkCapabilities.TRANSPORT_CELLULAR) }, "Cable".takeIf { has(NetworkCapabilities.TRANSPORT_ETHERNET) }, "Bluetooth".takeIf { has(NetworkCapabilities.TRANSPORT_BLUETOOTH) }, "through a VPN".takeIf { has(NetworkCapabilities.TRANSPORT_VPN) })
            val four = link.linkAddresses.firstOrNull { it.address.address.size == 4 }?.let { runCatching { Subnet.of("${it.address.hostAddress}/${it.prefixLength}") }.getOrNull() }
            val facts = buildList {
                add("Connected by" to kind.joinToString(", ").ifEmpty { "Something else" })
                add("Internet" to when { can.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) -> "Waiting for you to sign in"; can.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> "Working, as far as Android can tell"; else -> "Not working, as far as Android can tell" })
                link.linkAddresses.forEach { a -> add((if (a.address.address.size == 4) "IPv4 address" else if (a.address.isLinkLocalAddress) "IPv6 address, this network only" else "IPv6 address") to "${a.address.hostAddress?.substringBefore('%')}/${a.prefixLength}") }
                link.routes.filter { it.isDefaultRoute && it.gateway?.isAnyLocalAddress == false }.mapNotNull { it.gateway?.hostAddress }.distinct().forEach { add("Gateway" to it) }
                link.dnsServers.forEach { add("Name server" to it.hostAddress.orEmpty()) }
                if (link.isPrivateDnsActive) add("Private DNS" to (link.privateDnsServerName ?: "On"))
                link.domains?.takeIf { it.isNotBlank() }?.let { add("Search domain" to it) }
                if (wifi) c.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo?.let { w ->
                    if (w.rssi in -126..-1) add("Signal" to "${w.rssi} dBm, ${when { w.rssi >= -55 -> "strong"; w.rssi >= -67 -> "good"; w.rssi >= -75 -> "fair"; else -> "weak" }}")
                    if (w.linkSpeed > 0) add("Link speed" to "${w.linkSpeed} Mbps"); wifiChannel(w.frequency)?.let { (band, n) -> add("Channel" to "$n on $band") }
                }
                add("Counts your data" to if (can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) "No" else "Yes, or it may")
                link.interfaceName?.let { add("Interface" to it) }
            }
            return Connection(facts, link.dnsServers.firstOrNull()?.hostAddress, four?.facts()?.firstOrNull { it.first == "Broadcast" }?.second)
        }
        /** Bytes this app has sent and received since the phone started, or null when Android does not count them. */
        fun used(): Pair<Long, Long>? { val u = android.os.Process.myUid(); val s = TrafficStats.getUidTxBytes(u); val r = TrafficStats.getUidRxBytes(u); return if (s < 0 || r < 0) null else s to r }
    }
}
