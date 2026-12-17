package com.indian.iptv.data.remotecontrol

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

/** Device-admin screen-off and network details needed for phone-side Wake-on-LAN. */
object RemotePower {

    data class WakeDetails(val macAddress: String?, val broadcastAddress: String?)

    fun isAdminActive(context: Context): Boolean =
        manager(context).isAdminActive(adminComponent(context))

    /** Opens Android's one-time device-admin confirmation, when the TV supports it. */
    fun requestAdmin(context: Context): Boolean {
        val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(context))
            .putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Allow IPTV Remote to turn off the TV screen. No other device-admin policy is used.",
            )
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(context.packageManager) == null) return false
        Handler(Looper.getMainLooper()).post {
            runCatching { context.startActivity(intent) }
        }
        return true
    }

    /** Locks/turns off the screen only after the user explicitly activates device admin. */
    fun lockNow(context: Context): Boolean {
        if (!isAdminActive(context)) return false
        Handler(Looper.getMainLooper()).post {
            runCatching { manager(context).lockNow() }
        }
        return true
    }

    fun wakeDetails(): WakeDetails {
        val network = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().firstOrNull { network ->
                network.isUp && !network.isLoopback && network.inetAddresses.toList().any {
                    it is Inet4Address && it.isSiteLocalAddress
                }
            }
        }.getOrNull() ?: return WakeDetails(null, null)
        val mac = runCatching { network.hardwareAddress }.getOrNull()?.let { bytes ->
            bytes.joinToString(":") { String.format(Locale.ROOT, "%02X", it.toInt() and 0xff) }
        }
        val broadcast = network.interfaceAddresses.firstOrNull { address ->
            address.address is Inet4Address && address.address.isSiteLocalAddress
        }?.broadcast?.hostAddress
        return WakeDetails(mac, broadcast)
    }

    private fun manager(context: Context): DevicePolicyManager =
        context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    private fun adminComponent(context: Context): ComponentName =
        ComponentName(context, IptvDeviceAdminReceiver::class.java)
}
