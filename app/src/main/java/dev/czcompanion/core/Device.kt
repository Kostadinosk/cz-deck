package dev.czcompanion.core

/** Read-only telemetry script; prints key=value lines. Needs no root. */
val STATS_SCRIPT = """
export LC_ALL=C
echo "host=${'$'}(hostname)"
echo "os=${'$'}(. /etc/os-release 2>/dev/null; echo "${'$'}PRETTY_NAME")"
echo "kernel=${'$'}(uname -r)"
[ -r /proc/device-tree/model ] && echo "model=${'$'}(tr -d '\0' </proc/device-tree/model)"
df -P -B1 / | awk 'NR==2{print "disk_total="${'$'}2; print "disk_free="${'$'}4}'
awk '/^MemTotal:/{print "mem_total="${'$'}2*1024} /^MemAvailable:/{print "mem_free="${'$'}2*1024}' /proc/meminfo
awk '{print "uptime="int(${'$'}1)}' /proc/uptime
[ -r /sys/class/thermal/thermal_zone0/temp ] && echo "temp=${'$'}(cat /sys/class/thermal/thermal_zone0/temp)"
for d in /sys/class/power_supply/*; do
  [ "${'$'}(cat "${'$'}d/type" 2>/dev/null)" = Battery ] || continue
  [ -r "${'$'}d/capacity" ] && echo "battery=${'$'}(cat "${'$'}d/capacity")"
  [ -r "${'$'}d/status" ] && echo "charge=${'$'}(cat "${'$'}d/status")"
  break
done
command -v ip >/dev/null && echo "ip=${'$'}(ip -4 -o addr show scope global | awk '{split(${'$'}4,a,"/"); printf "%s ", a[1]}')"
true
""".trimIndent()

data class DeviceStats(
    val host: String = "",
    val os: String = "",
    val kernel: String = "",
    val model: String = "",
    val diskTotal: Long = 0,
    val diskFree: Long = 0,
    val memTotal: Long = 0,
    val memFree: Long = 0,
    val uptimeSeconds: Long = 0,
    val temperatureC: Double? = null,
    val battery: Int? = null,
    val charge: String? = null,
    val ip: String = "",
)

fun parseStats(output: String): DeviceStats {
    val m = output.lineSequence().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=').trim() }
    fun long(k: String) = m[k]?.toLongOrNull() ?: 0
    return DeviceStats(
        host = m["host"].orEmpty(), os = m["os"].orEmpty(), kernel = m["kernel"].orEmpty(), model = m["model"].orEmpty(),
        diskTotal = long("disk_total"), diskFree = long("disk_free"), memTotal = long("mem_total"), memFree = long("mem_free"),
        uptimeSeconds = long("uptime"), temperatureC = m["temp"]?.toDoubleOrNull()?.div(1000),
        battery = m["battery"]?.toIntOrNull()?.coerceIn(0, 100), charge = m["charge"]?.takeIf { it.isNotEmpty() },
        ip = m["ip"].orEmpty(),
    )
}

fun formatBytes(n: Long): String {
    var v = n.toDouble()
    var unit = 0
    val units = listOf("B", "KB", "MB", "GB", "TB")
    while (kotlin.math.abs(v) >= 1024 && unit < units.lastIndex) {
        v /= 1024
        unit++
    }
    return if (unit == 0 || kotlin.math.abs(v) >= 100) "${Math.round(v)} ${units[unit]}" else String.format(java.util.Locale.US, "%.1f %s", v, units[unit])
}
