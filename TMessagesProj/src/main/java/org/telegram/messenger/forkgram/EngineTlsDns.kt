package org.telegram.messenger.forkgram

import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject

internal object EngineTlsDns {
    private fun allowed(value: InetAddress): Boolean =
        !value.isAnyLocalAddress && !value.isLoopbackAddress && !value.isLinkLocalAddress &&
            !value.isSiteLocalAddress && !value.isMulticastAddress &&
            (value.address.size != 16 || value.address[0].toInt() and 0xfe != 0xfc)

    fun resolve(host: String): List<InetAddress> {
        val system = try {
            InetAddress.getAllByName(host).filter(::allowed).sortedBy { it !is Inet4Address }
        } catch (_: Exception) {
            emptyList()
        }
        if (system.isNotEmpty()) return system
        if (!host.matches(Regex("kws[0-9]+(?:-1)?[.][a-zA-Z0-9.-]+"))) return emptyList()
        // The previous WebSocket transport used this DNS fallback if the system lookup failed.
        // HTTPS validation and a numeric-only answer keep the TLS peer identity independent of DNS.
        val url = URI("https", "dns.google", "/resolve", "name=$host&type=A", null).toURL()
        val connection = url.openConnection() as HttpsURLConnection
        return try {
            connection.connectTimeout = 1000
            connection.readTimeout = 2000
            connection.instanceFollowRedirects = false
            if (connection.responseCode != 200) return emptyList()
            val body = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (body.size() + count > 32768) return emptyList()
                    body.write(buffer, 0, count)
                }
            }
            val answers = JSONObject(body.toString("UTF-8")).optJSONArray("Answer") ?: return emptyList()
            buildList {
                for (i in 0 until answers.length()) {
                    val answer = answers.optJSONObject(i) ?: continue
                    if (answer.optInt("type") != 1) continue
                    val components = answer.optString("data").split(".")
                    if (components.size != 4) continue
                    val numbers = components.map { it.toIntOrNull() }
                    if (numbers.any { it == null || it !in 0..255 }) continue
                    val address = InetAddress.getByAddress(numbers.map { it!!.toByte() }.toByteArray())
                    if (allowed(address)) add(address)
                }
            }.distinct()
        } catch (_: Exception) {
            emptyList()
        } finally {
            connection.disconnect()
        }
    }
}
