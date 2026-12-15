package com.zen.wallet

import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import com.funkatronics.encoders.Base58
import com.solanamobile.seekerconnect.SeekerConnectException
import com.zen.SigningHostActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest
import java.net.HttpURLConnection
import java.net.URL

/**
 * Sends real SOL from the connected account.
 *
 * The transaction is built here (one System Program transfer), given
 * a fresh blockhash from the selected cluster, and handed to the
 * wallet through `signAndSendTransactions` — the wallet signs it and
 * broadcasts it. The signature that comes back is the real one; the
 * caller can look it up on an explorer.
 *
 * Nothing is simulated: if the wallet is not reachable the call
 * throws, and the UI says so instead of pretending the money moved.
 */
object SendController {

    /** The activity used to launch the wallet. Set by MainActivity. */
    var host: ComponentActivity? = null

    /**
     * Application context for launching the signing trampoline
     * when [host] is gone. Set by MainActivity and by the overlay
     * service; deliberately never cleared — it is the application
     * context, so retaining it for the process lifetime (the
     * overlay case: activity destroyed, service alive) is safe.
     */
    var appContext: Context? = null

    private var signingHostDeferred: CompletableDeferred<ComponentActivity>? = null

    /** Delivers the trampoline activity to [awaitSigningHost]. */
    internal fun deliverSigningHost(activity: ComponentActivity) {
        signingHostDeferred?.complete(activity)
    }

    /**
     * The activity to sign from: MainActivity when alive, else a
     * freshly launched [SigningHostActivity] (owner report:
     * sending from the floating island after Zen's activity was
     * closed failed with "Open Zen to sign this transfer.").
     * The trampoline is finished by [execute] once signing
     * returns. Throws that same message only when no activity
     * can be provided at all.
     */
    private suspend fun awaitSigningHost(): ComponentActivity {
        host?.takeIf { !it.isFinishing && !it.isDestroyed }?.let { return it }
        val context = appContext
            ?: throw IllegalStateException("Open Zen to sign this transfer.")
        val deferred = CompletableDeferred<ComponentActivity>()
        signingHostDeferred = deferred
        try {
            context.startActivity(
                Intent(context, SigningHostActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (e: Exception) {
            if (signingHostDeferred === deferred) signingHostDeferred = null
            throw IllegalStateException("Open Zen to sign this transfer.", e)
        }
        val activity = withTimeoutOrNull(15_000) { deferred.await() }
        if (signingHostDeferred === deferred) signingHostDeferred = null
        return activity?.takeIf { !it.isFinishing && !it.isDestroyed }
            ?: throw IllegalStateException("Open Zen to sign this transfer.")
    }

    /**
     * Registered by the view model so the wallet client stays private
     * to it. Takes unsigned transaction payloads and returns the
     * signed payloads (the wallet signs; submitting is done here).
     */
    var submit: (suspend (ComponentActivity, List<ByteArray>) -> List<ByteArray>)? = null

    /**
     * Sends [lamports] to [destination] (base58). Returns the base58
     * signature of the submitted transaction.
     */
    suspend fun send(
        destination: String,
        lamports: Long,
        network: SolanaNetwork,
    ): String {
        require(lamports > 0) { "Enter an amount first." }

        val to = try {
            Base58.decode(destination)
        } catch (e: Exception) {
            throw IllegalArgumentException("That is not a valid Solana address.")
        }
        require(to.size == 32) { "That is not a valid Solana address." }

        val blockhash = withContext(Dispatchers.IO) { latestBlockhash(network) }
        val transaction = withContext(Dispatchers.Default) {
            buildTransfer(lamports = lamports, to = to, blockhash = blockhash)
        }

        return execute(transaction, network)
    }

    /**
     * Simulate, sign through the wallet, and broadcast one built
     * transaction. Returns the cluster signature.
     */
    private suspend fun execute(transaction: ByteArray, network: SolanaNetwork): String {
        val activity = awaitSigningHost()
        val signer = submit
            ?: throw IllegalStateException("Wallet is not ready yet.")

        // Preflight exactly like the wallet will: if the cluster
        // itself rejects this transfer (amount over the balance,
        // a brand-new recipient below the rent minimum, ...), say
        // so here with the cluster's own reason instead of letting
        // the wallet refuse it unexplained. A failed simulation
        // *call* does not block the send — only a failed simulation
        // *result* does.
        val simulationError = withContext(Dispatchers.IO) {
            runCatching { simulateError(network, transaction) }.getOrNull()
        }
        if (simulationError != null) {
            throw IllegalStateException(
                "This transfer would fail on ${network.label}: $simulationError. " +
                    "Check the amount, your ${network.label} balance, and that the " +
                    "receiving account exists on ${network.label}.",
            )
        }
        val signedPayloads = try {
            signer(activity, listOf(transaction))
        } catch (e: SeekerConnectException) {
            throw IllegalStateException(declineMessage(e, network), e)
        } finally {
            // The trampoline's job is done either way: finish it
            // so the user lands back in the app the island was
            // floating over. MainActivity is never finished here.
            if (activity is SigningHostActivity) activity.finish()
        }
        val signedTransaction = signedPayloads.firstOrNull()
            ?: throw IllegalStateException("The wallet returned no signed transaction.")

        // The wallet signs; broadcasting is ours. (Seeker Wallet
        // reports supportsSignAndSendTransactions=false, so the
        // sign-only path is the normal one — see MainViewModel.)
        return withContext(Dispatchers.IO) {
            try {
                submitTransaction(network, signedTransaction)
            } catch (e: Exception) {
                throw IllegalStateException(
                    "The wallet signed this transfer, but sending it to " +
                        "${network.label} failed: ${e.message}. Try again.",
                    e,
                )
            }
        }
    }

    /** `getLatestBlockhash` — a transfer needs a recent one to be valid. */
    private fun latestBlockhash(network: SolanaNetwork): ByteArray {
        val params = org.json.JSONArray()
            .put(JSONObject().put("commitment", "confirmed"))
        val hash = rpcResult(network, "getLatestBlockhash", params)
            .getJSONObject("value")
            .getString("blockhash")
        return Base58.decode(hash)
    }

    /**
     * Runs `simulateTransaction` (no signature verification, so the
     * unsigned wallet payload can be checked as-is) and returns the
     * cluster's error text, or null when the transfer simulates fine.
     */
    private fun simulateError(network: SolanaNetwork, transaction: ByteArray): String? {
        val params = org.json.JSONArray()
            .put(Base58.encodeToString(transaction))
            .put(
                JSONObject()
                    .put("encoding", "base58")
                    .put("commitment", "confirmed")
                    .put("sigVerify", false)
                    .put("replaceRecentBlockhash", true),
            )
        val value = rpcResult(network, "simulateTransaction", params)
            .getJSONObject("value")
        if (!value.has("err") || value.isNull("err")) return null
        return value.get("err").toString()
    }

    /** One JSON-RPC call; returns the `result` object. */
    private fun rpcResult(
        network: SolanaNetwork,
        method: String,
        params: org.json.JSONArray,
    ): JSONObject = rpcRaw(network, method, params) as JSONObject

    /** One JSON-RPC call; returns the raw `result` (object, array, …). */
    private fun rpcRaw(
        network: SolanaNetwork,
        method: String,
        params: org.json.JSONArray,
    ): Any {
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", method)
            .put("params", params)
            .toString()

        val connection = URL(network.rpcUrl).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("rpc $code")

            val json = JSONObject(text)
            if (json.has("error")) throw IOException("rpc error: ${json.opt("error")}")
            return json.get("result")
        } finally {
            connection.disconnect()
        }
    }

    /** SPL token transfer (transferChecked) to another account. */
    suspend fun sendToken(
        destination: String,
        amountBaseUnits: Long,
        mintBase58: String,
        decimals: Int,
        network: SolanaNetwork,
    ): String {
        require(amountBaseUnits > 0) { "Enter an amount first." }
        val to = try {
            Base58.decode(destination)
        } catch (e: Exception) {
            throw IllegalArgumentException("That is not a valid Solana address.")
        }
        require(to.size == 32) { "That is not a valid Solana address." }
        val mint = Base58.decode(mintBase58)
        val blockhash = withContext(Dispatchers.IO) { latestBlockhash(network) }
        // Source account: the token account holding enough for this
        // transfer (largest first), falling back to the canonical ATA
        // so a fresh account still gets an idempotent create + a
        // cluster error that names the real problem.
        val source = withContext(Dispatchers.IO) {
            val ownerBase58 = WalletSession.address.value
                ?: throw IllegalStateException("Connect a wallet first.")
            val accounts = tokenAccounts(network, ownerBase58, mintBase58)
                .sortedByDescending { it.second }
            accounts.firstOrNull { it.second >= amountBaseUnits }?.first
                ?: accounts.firstOrNull()?.first
                ?: Base58.encodeToString(
                    associatedTokenAddress(Base58.decode(ownerBase58), mint),
                )
        }
        val transaction = withContext(Dispatchers.Default) {
            buildTokenTransfer(
                amountBaseUnits, to, mint, decimals, blockhash,
                Base58.decode(source),
            )
        }
        return execute(transaction, network)
    }

    /**
     * Every token account the owner has for one mint, as
     * `(account address, base units)`. Wallets often hold the same
     * token in more than one account (or outside the canonical ATA);
     * reading only the ATA reported 0 and blocked the send.
     */
    suspend fun tokenAccounts(
        network: SolanaNetwork,
        ownerBase58: String,
        mintBase58: String,
    ): List<Pair<String, Long>> = withContext(Dispatchers.IO) {
        try {
            val params = org.json.JSONArray()
                .put(ownerBase58)
                .put(JSONObject().put("mint", mintBase58))
                .put(
                    JSONObject()
                        .put("encoding", "jsonParsed")
                        .put("commitment", "confirmed"),
                )
            val result = rpcRaw(network, "getTokenAccountsByOwner", params) as JSONObject
            val value = result.optJSONArray("value") ?: return@withContext emptyList()
            val out = ArrayList<Pair<String, Long>>(value.length())
            for (index in 0 until value.length()) {
                val entry = value.optJSONObject(index) ?: continue
                val address = entry.optString("pubkey")
                val amount = entry.optJSONObject("account")
                    ?.optJSONObject("data")
                    ?.optJSONObject("parsed")
                    ?.optJSONObject("info")
                    ?.optJSONObject("tokenAmount")
                    ?.optString("amount")
                    ?.toLongOrNull()
                if (address.isNotEmpty() && amount != null) out += address to amount
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Balance (base units) across all of the owner's accounts for a mint. */
    suspend fun tokenBalanceBaseUnits(
        network: SolanaNetwork,
        ownerBase58: String,
        mintBase58: String,
    ): Long = tokenAccounts(network, ownerBase58, mintBase58).sumOf { it.second }

    private val tokenProgramId: ByteArray
        get() = Base58.decode("TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA")
    private val associatedTokenProgramId: ByteArray
        get() = Base58.decode("ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL")
    private val systemProgramId: ByteArray get() = ByteArray(32)

    internal fun associatedTokenAddress(owner: ByteArray, mint: ByteArray): ByteArray =
        findProgramAddress(
            listOf(owner, tokenProgramId, mint),
            associatedTokenProgramId,
        )

    private fun findProgramAddress(seeds: List<ByteArray>, programId: ByteArray): ByteArray {
        val marker = "ProgramDerivedAddress".toByteArray()
        for (bump in 255 downTo 0) {
            val digest = MessageDigest.getInstance("SHA-256")
            seeds.forEach { digest.update(it) }
            digest.update(bump.toByte())
            digest.update(programId)
            digest.update(marker)
            val candidate = digest.digest()
            if (!isOnEd25519Curve(candidate)) return candidate
        }
        throw IllegalStateException("No viable program-derived address")
    }

    /** True when the bytes decompress to a valid ed25519 point (so it is NOT a PDA). */
    private fun isOnEd25519Curve(bytes: ByteArray): Boolean {
        return try {
            val p = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
            val d = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(p)).mod(p)
            val littleEndian = bytes.reversed().toByteArray()
            val yBytes = littleEndian.copyOf()
            yBytes[0] = (yBytes[0].toInt() and 0x7f).toByte()
            val y = BigInteger(yBytes).mod(p)
            val y2 = y.multiply(y).mod(p)
            val u = y2.subtract(BigInteger.ONE).mod(p)
            val v = d.multiply(y2).add(BigInteger.ONE).mod(p)
            if (v == BigInteger.ZERO) return false
            val x2 = u.multiply(v.modInverse(p)).mod(p)
            x2 == BigInteger.ZERO || x2.modPow(p.subtract(BigInteger.ONE).shiftRight(1), p) == BigInteger.ONE
        } catch (e: Exception) {
            false
        }
    }

    private fun buildTokenTransfer(
        amountBaseUnits: Long,
        to: ByteArray,
        mint: ByteArray,
        decimals: Int,
        blockhash: ByteArray,
        sourceAccount: ByteArray,
    ): ByteArray {
        require(blockhash.size == 32) { "Bad blockhash" }
        require(sourceAccount.size == 32) { "Bad token account" }
        val from = WalletSession.address.value?.let { Base58.decode(it) }
            ?: throw IllegalStateException("Connect a wallet first.")
        require(from.size == 32) { "Bad account" }
        val sourceAta = sourceAccount
        val destAta = associatedTokenAddress(to, mint)

        val out = ArrayList<Byte>(512)
        fun u8(value: Int) = out.add(value.toByte())
        fun shortVec(value: Int) {
            var v = value
            while (true) {
                var element = v and 0x7f
                v = v ushr 7
                if (v == 0) {
                    u8(element)
                    return
                }
                element = element or 0x80
                u8(element)
            }
        }
        fun bytes(value: ByteArray) {
            for (b in value) out.add(b)
        }

        shortVec(1)
        bytes(ByteArray(64))

        // Keys: 0 from (signer, writable), 1 source ATA (writable),
        // 2 dest ATA (writable), 3 mint, 4 token program,
        // 5 recipient, 6 system program, 7 associated token program
        // (all readonly unsigned).
        u8(1); u8(0); u8(5)
        shortVec(8)
        bytes(from)
        bytes(sourceAta)
        bytes(destAta)
        bytes(mint)
        bytes(tokenProgramId)
        bytes(to)
        bytes(systemProgramId)
        bytes(associatedTokenProgramId)

        bytes(blockhash)

        shortVec(2)
        // Create the destination ATA if needed (idempotent).
        u8(7)
        shortVec(6); u8(0); u8(2); u8(5); u8(3); u8(6); u8(4)
        shortVec(1); u8(1)
        // transferChecked(source, mint, dest, authority).
        u8(4)
        shortVec(4); u8(1); u8(3); u8(2); u8(0)
        shortVec(10); u8(12)
        var left = amountBaseUnits
        repeat(8) {
            u8((left and 0xff).toInt())
            left = left ushr 8
        }
        u8(decimals)

        return out.toByteArray()
    }

    /**
     * A legacy transaction with one System Program transfer
     * instruction and an empty signature slot for the wallet to fill.
     *
     * Wire layout: signature count, signatures, message header,
     * account keys, recent blockhash, instructions.
     */
    private fun buildTransfer(lamports: Long, to: ByteArray, blockhash: ByteArray): ByteArray {
        require(blockhash.size == 32) { "Bad blockhash" }

        // The fee payer is the connected account itself.
        val from = WalletSession.address.value?.let { Base58.decode(it) }
            ?: throw IllegalStateException("Connect a wallet first.")
        require(from.size == 32) { "Bad account" }

        val systemProgram = ByteArray(32) // base58 "11111111111111111111111111111111"

        val out = ArrayList<Byte>(256)
        fun u8(value: Int) = out.add(value.toByte())
        fun shortVec(value: Int) {
            var v = value
            while (true) {
                var element = v and 0x7f
                v = v ushr 7
                if (v == 0) {
                    u8(element)
                    return
                }
                element = element or 0x80
                u8(element)
            }
        }
        fun bytes(value: ByteArray) {
            for (b in value) out.add(b)
        }

        // One required signature, left empty for the wallet.
        shortVec(1)
        bytes(ByteArray(64))

        // Header: 1 signer, 0 readonly signed, 1 readonly unsigned (the program).
        u8(1)
        u8(0)
        u8(1)

        // Account keys: fee payer, recipient, system program.
        shortVec(3)
        bytes(from)
        bytes(to)
        bytes(systemProgram)

        bytes(blockhash)

        // One instruction: system transfer.
        shortVec(1)
        u8(2) // program id index
        shortVec(2)
        u8(0)
        u8(1)
        shortVec(12)
        u8(2) // instruction discriminant: transfer
        u8(0)
        u8(0)
        u8(0)
        var left = lamports
        repeat(8) {
            u8((left and 0xff).toInt())
            left = left ushr 8
        }

        return out.toByteArray()
    }

    /** Lamports in one SOL. */
    const val LAMPORTS_PER_SOL: Long = 1_000_000_000L

    /**
     * Broadcasts a wallet-signed transaction via `sendTransaction`
     * and returns its signature (the RPC result).
     */
    private fun submitTransaction(network: SolanaNetwork, signedTransaction: ByteArray): String {
        val params = org.json.JSONArray()
            .put(Base58.encodeToString(signedTransaction))
            .put(
                JSONObject()
                    .put("encoding", "base58")
                    .put("skipPreflight", false)
                    .put("preflightCommitment", "confirmed")
                    .put("maxRetries", 3),
            )
        return rpcRaw(network, "sendTransaction", params) as String
    }

    /**
     * What a wallet-side refusal actually means, in plain words.
     *
     * AUTHORIZATION_DECLINED: no approval prompt necessarily ever
     * appeared — the wallet refused to even start because the stored
     * authorization is not valid on this chain (for example it was
     * granted on the other cluster, or revoked in the wallet).
     * REQUEST_DECLINED: the wallet saw this transfer and would not
     * sign/submit it — either rejected in the wallet's own prompt, or
     * the transaction fails on this cluster (amount over balance).
     */
    private fun declineMessage(e: SeekerConnectException, network: SolanaNetwork): String {
        val text = when (e.code) {
            SeekerConnectException.Code.AUTHORIZATION_DECLINED ->
                "The wallet declined the connection on ${network.label}. " +
                    "Reconnect your wallet (on ${network.label}), then try again."
            SeekerConnectException.Code.REQUEST_DECLINED ->
                "The wallet declined this transfer on ${network.label}. " +
                    "If you didn't reject it in the wallet, the amount may be " +
                    "more than your ${network.label} balance — check and try again."
            SeekerConnectException.Code.NO_WALLET_FOUND ->
                "No Solana wallet was found on this device."
            SeekerConnectException.Code.ASSOCIATION_FAILED ->
                "The wallet didn't complete the connection. Try again."
            SeekerConnectException.Code.SESSION_CLOSED,
            SeekerConnectException.Code.CANCELLED ->
                "The wallet session ended before signing finished. On Seeker this also " +
                    "happens when the prompt is declined, or when the wallet app's own " +
                    "network is not ${network.label} (\"network mismatch\" — set the " +
                    "wallet itself to ${network.label} and try again)."
            SeekerConnectException.Code.WALLET_ERROR ->
                "The wallet reported an error: ${e.message}"
        }
        return text + walletDetail(e)
    }

    /** The wallet's own error text, when it sent one, for diagnosis. */
    private fun walletDetail(e: SeekerConnectException): String {
        val detail = e.cause?.message?.trim().orEmpty()
        return if (detail.isEmpty() || detail == e.message) "" else " (Wallet: $detail)"
    }
}
