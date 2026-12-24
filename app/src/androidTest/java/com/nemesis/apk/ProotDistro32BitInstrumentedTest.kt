package com.nemesis.apk

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in 32-bit acceptance run (CI emulator): installs BOTH Linux environments
 * through the exact code path used on-device (`mobile_agent.environment_install`
 * -> `proot_runtime.install`), then runs real commands in each guest.
 *
 * Gated on `-e ci32bit true` (or `-e releaseSandbox true`) so it never runs by
 * accident on a personal device: installing Alpine + Debian downloads several
 * hundred MB into the app's private files.
 *
 * Run with an APK that contains exactly one 32-bit ABI (`armeabi-v7a` or
 * `x86`): the process must be 32-bit and the detected process ABI selects the
 * matching rootfs (Alpine `armhf`/`x86`, Debian `arm`/`i686`).
 */
@RunWith(AndroidJUnit4::class)
class ProotDistro32BitInstrumentedTest {
    private val ins get() = InstrumentationRegistry.getInstrumentation()

    private fun jsonOf(value: PyObject): JSONObject =
        JSONObject(Python.getInstance().getModule("json").callAttr("dumps", value).toString())

    private fun bash(agent: PyObject, command: String, seconds: Int): JSONObject =
        jsonOf(agent.callAttr("_execute_bash", command, seconds, null))

    private fun assertBashOk(agent: PyObject, command: String, vararg markers: String): String {
        val result = bash(agent, command, 300)
        val output = result.optString("output")
        assertTrue("guest command failed: error=${result.optString("error")} output=${output.takeLast(1500)}",
                   result.optBoolean("success"))
        for (marker in markers) {
            assertTrue("marker '$marker' missing in guest output: ${output.takeLast(1500)}",
                       output.contains(marker))
        }
        return output
    }

    @Test fun installsAlpineAndDebian32Bit() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("ci32bit") == "true" || args.getString("releaseSandbox") == "true")
        val context = ins.targetContext
        assertFalse("32-bit APK must run in a 32-bit process", android.os.Process.is64Bit())
        val abi = AgentRuntimeBootstrap.processAbi()
        assertTrue("expected a 32-bit process ABI (x86 or armeabi-v7a), got $abi",
                   abi == "x86" || abi == "armeabi-v7a")

        if (!Python.isStarted()) Python.start(AndroidPlatform(context))
        val agent = Python.getInstance().getModule("mobile_agent")
        val dns = (context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
            .activeNetwork?.let { network ->
                (context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager)
                    .getLinkProperties(network)?.dnsServers.orEmpty()
                    .mapNotNull { it.hostAddress?.substringBefore('%') }
            }.orEmpty().joinToString(",")
        agent.callAttr("configure", context.filesDir.absolutePath, -1, "", "",
                       context.applicationInfo.nativeLibraryDir, abi, dns)

        // ---- Alpine: fresh download + signed packages + user/sudo, in-process ----
        val alpineInstall = JSONObject(agent.callAttr("environment_install", "alpine").toString())
        assertTrue("Alpine install failed: ${alpineInstall.optString("error").takeLast(2000)}",
                   alpineInstall.optBoolean("installed") && alpineInstall.optBoolean("toolchain_ready"))
        val alpineProgress = JSONObject(agent.callAttr("environment_install_progress", "alpine").toString())
        assertEquals("complete", alpineProgress.optString("phase"))
        assertEquals(100, alpineProgress.optInt("percent"))
        val alpineLog = JSONObject(agent.callAttr("environment_install_log", "alpine").toString())
        assertTrue("Alpine install log must contain the [verify] step",
                   alpineLog.optString("log").contains("[verify]"))
        assertTrue("Alpine selection failed",
                   JSONObject(agent.callAttr("environment_set", "alpine").toString()).optBoolean("success"))
        assertBashOk(agent, """
            set -eu
            cat /etc/alpine-release
            python3 -c 'import struct; print("PTR="+str(struct.calcsize("P")))'
            node --version
            git --version
            id nemesis
            printf 'nemesis123\n' | su -s /bin/sh -c 'sudo -S -p NEMESIS_PROMPT id -un' nemesis
        """.trimIndent(), "3.22.8", "PTR=4", "nemesis")

        // ---- Debian: fresh download + host-fetched .deb + offline dpkg install ----
        val debianInstall = JSONObject(agent.callAttr("environment_install", "debian").toString())
        assertTrue("Debian install failed: ${debianInstall.optString("error").takeLast(2000)}",
                   debianInstall.optBoolean("installed") && debianInstall.optBoolean("toolchain_ready"))
        val debianProgress = JSONObject(agent.callAttr("environment_install_progress", "debian").toString())
        assertEquals("complete", debianProgress.optString("phase"))
        assertEquals(100, debianProgress.optInt("percent"))
        assertTrue("Debian selection failed",
                   JSONObject(agent.callAttr("environment_set", "debian").toString()).optBoolean("success"))
        assertBashOk(agent, """
            set -eu
            grep -F 'VERSION_CODENAME=trixie' /etc/os-release
            dpkg --version | head -n 1
            python3 --version
            node --version
            git --version
            id nemesis
        """.trimIndent(), "trixie", "dpkg", "Python 3.", "nemesis")

        ins.sendStatus(0, android.os.Bundle().apply {
            putString("proof", "32-bit $abi: Alpine 3.22.8 and Debian 13 (trixie) installed via proot_runtime, verified, selected and executed.")
        })
    }
}
