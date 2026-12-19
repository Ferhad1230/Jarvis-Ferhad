package com.jarvis.android.core

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * shell.py təhlükəsizlik siyahılarının portu + telefon tərəfində əlavə allowlist.
 * Qərar: BLOCK → heç vaxt icra olunmur; ALLOW → avtomatik; CONFIRM → istifadəçi təsdiqi tələb olunur.
 * (PC tərəfdə shell.py və remote_gateway.py yenidən yoxlayır — iki qat müdafiə.)
 */
object Safety {
    enum class Verdict { BLOCK, ALLOW, CONFIRM }
    data class Result(val verdict: Verdict, val reason: String)

    private val BLOCKED = listOf(
        "mkfs", "dd if=", ":(){:|:&};:", "shutdown", "reboot", "halt", ">:",
        "rm -rf /", "sudo rm -rf", "diskutil erase", "diskutil apfs deletecontainer",
        "format ", "diskpart", "bcdedit", "vssadmin delete", "cipher /w", "del /s", "rd /s", "rmdir /s",
        "remove-item -recurse", "clear-disk", "remove-partition", "restart-computer", "stop-computer",
        "set-executionpolicy", "reg delete", "sc delete",
    )

    private val UNSAFE_PREFIXES = listOf(
        "rm ", "mv ", "cp ", "chmod ", "chown ", "sudo ",
        "del ", "erase ", "rd ", "rmdir ", "move ", "ren ", "rename ", "icacls ", "takeown ", "attrib ", "runas ",
        "remove-item", "move-item", "rename-item", "set-acl",
    )

    /** Yalnız oxuma xarakterli əmrlər — metasimvol yoxdursa avtomatik icazə. */
    private val ALLOW_FIRST = setOf(
        "ls", "dir", "pwd", "whoami", "hostname", "date", "uname", "df", "uptime", "ipconfig", "ifconfig",
        "tasklist", "systeminfo", "ver", "echo", "cat", "type", "head", "tail", "wc", "free", "ps",
        "get-date", "get-childitem", "get-process", "get-location", "get-content", "get-computerinfo",
        "write-output", "get-volume", "get-netipaddress",
    )

    private val META = Regex("[;&|<>`\n\r]|\\$\\(")

    fun classifyShell(command: String, mode: String): Result {
        val cmd = command.trim()
        if (cmd.isEmpty()) return Result(Verdict.BLOCK, "Boş əmr.")
        if (mode == "off") return Result(Verdict.BLOCK, "Uzaq shell tənzimləmələrdə söndürülüb.")
        val low = cmd.lowercase()
        for (b in BLOCKED) if (low.contains(b)) return Result(Verdict.BLOCK, "Təhlükəli nümunə bloklandı: ${b.trim()}")
        for (p in UNSAFE_PREFIXES) if (low.startsWith(p)) {
            return Result(Verdict.CONFIRM, "Fayl/icazə dəyişən əmr: ${p.trim()}")
        }
        if (mode == "confirm") return Result(Verdict.CONFIRM, "Hər shell əmri təsdiq tələb edir.")
        val first = low.split(Regex("\\s+")).first()
        if (META.containsMatchIn(cmd)) return Result(Verdict.CONFIRM, "Zəncirləmə/yönləndirmə simvolları var.")
        return if (first in ALLOW_FIRST) Result(Verdict.ALLOW, "allowlist")
        else Result(Verdict.CONFIRM, "'$first' allowlist-də deyil.")
    }
}

/** İstifadəçi təsdiqi: Controller sorğunu UI-yə çıxarır, cavab gələnə qədər suspend edir. */
data class PendingConfirm(val title: String, val detail: String, val danger: Boolean, val answer: CompletableDeferred<Boolean>)

class ConfirmGate {
    private val _pending = MutableStateFlow<PendingConfirm?>(null)
    val pending: StateFlow<PendingConfirm?> = _pending.asStateFlow()
    private val mutex = Mutex()

    suspend fun ask(title: String, detail: String, danger: Boolean = true): Boolean = mutex.withLock {
        val d = CompletableDeferred<Boolean>()
        _pending.value = PendingConfirm(title, detail, danger, d)
        val ok = withTimeoutOrNull(60_000) { d.await() } ?: false
        _pending.value = null
        ok
    }

    fun resolve(ok: Boolean) {
        _pending.value?.answer?.complete(ok)
    }
}

/** Alət çağırışı zamanı runtime icazə istəmək üçün (təqvim, kontakt, bildiriş, kamera...). */
object PermissionGate {
    private var launcher: ActivityResultLauncher<Array<String>>? = null
    private var pending: CompletableDeferred<Boolean>? = null
    private val mutex = Mutex()

    fun register(act: ComponentActivity) {
        launcher = act.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
            pending?.complete(res.values.all { it })
        }
    }

    fun unregister() {
        launcher = null
    }

    fun has(ctx: Context, perm: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

    suspend fun ensure(ctx: Context, perms: Array<String>): Boolean {
        val missing = perms.filter { !has(ctx, it) }
        if (missing.isEmpty()) return true
        val l = launcher ?: return false
        return mutex.withLock {
            val d = CompletableDeferred<Boolean>()
            pending = d
            withContext(Dispatchers.Main) { l.launch(missing.toTypedArray()) }
            val ok = withTimeoutOrNull(90_000) { d.await() } ?: false
            pending = null
            ok && perms.all { has(ctx, it) }
        }
    }
}
