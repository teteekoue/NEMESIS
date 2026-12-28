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
 * Opt-in 32-bit acceptance runs (CI emulator): each method installs ONE Linux
 * environment through the exact code path used on-device
 * (`mobile_agent.environment_install` -> `proot_runtime.install`), then runs
 * real commands in the guest. Separate methods let CI bound and report each
 * distribution independently (Alpine downloads are fast; Debian's are not).
 *
 * Gated on `-e ci32bit true` (or `-e releaseSandbox true`) so they never run
 * by accident on a personal device: installing Alpine + Debian downloads
 * several hundred MB into the app's private files.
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

    /** Configures the Python agent exactly as the app does; returns (agent, process ABI). */
    private fun configuredAgent(): Pair<PyObject, String> {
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
        return agent to abi
    }

    /** Installs a distribution through the app, checks completion, selects it. */
    private fun installAndSelect(agent: PyObject, distro: String) {
        val install = JSONObject(agent.callAttr("environment_install", distro).toString())
        assertTrue("$distro install failed: ${install.optString("error").takeLast(6000)}",
                   install.optBoolean("installed") && install.optBoolean("toolchain_ready"))
        val progress = JSONObject(agent.callAttr("environment_install_progress", distro).toString())
        assertEquals("complete", progress.optString("phase"))
        assertEquals(100, progress.optInt("percent"))
        assertTrue("$distro selection failed",
                   JSONObject(agent.callAttr("environment_set", distro).toString()).optBoolean("success"))
    }

    private fun proof(message: String) {
        ins.sendStatus(0, android.os.Bundle().apply { putString("proof", message) })
    }

    @Test fun alpineInstalls32Bit() {
        val (agent, abi) = configuredAgent()
        // ---- Alpine: fresh download + signed packages + user/sudo, in-process ----
        installAndSelect(agent, "alpine")
        val alpineLog = JSONObject(agent.callAttr("environment_install_log", "alpine").toString())
        // Beta.22+: required proofs are host-filesystem based ([verify-host]);
        // accept the legacy combined [verify] label as well.
        assertTrue("Alpine install log must contain the [verify-host] step",
                   alpineLog.optString("log").let { it.contains("[verify-host]") || it.contains("[verify]") })
        assertBashOk(agent, """
            set -eu
            cat /etc/alpine-release
            python3 -c 'import struct; print("PTR="+str(struct.calcsize("P")))'
            node --version
            git --version
            id nemesis
            printf 'nemesis123\n' | su -s /bin/sh -c 'sudo -S -p NEMESIS_PROMPT id -un' nemesis
        """.trimIndent(), "3.22.8", "PTR=4", "nemesis")
        proof("32-bit $abi: Alpine 3.22.8 installed via proot_runtime, verified, selected and executed.")
    }

    @Test fun debianInstalls32Bit() {
        val (agent, abi) = configuredAgent()
        // ---- Debian: fresh download + host-fetched .deb + offline dpkg install ----
        installAndSelect(agent, "debian")
        assertBashOk(agent, """
            set -eu
            grep -F 'VERSION_CODENAME=trixie' /etc/os-release
            dpkg --version | head -n 1
            python3 --version
            node --version
            git --version
            id nemesis
        """.trimIndent(), "trixie", "dpkg", "Python 3.", "nemesis")
        proof("32-bit $abi: Debian 13 (trixie) installed via proot_runtime, verified, selected and executed.")
    }
}
