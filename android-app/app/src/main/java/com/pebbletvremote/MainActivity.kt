package com.pebbletvremote

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import kotlin.concurrent.thread
import com.google.android.material.R as M

class MainActivity : AppCompatActivity() {
    private val adapter = TvAdapter()
    private var tvs = listOf<Tv>()

    override fun onCreate(savedInstanceState: Bundle?) {
        DynamicColors.applyToActivityIfAvailable(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        val list = findViewById<ListView>(R.id.list)
        list.adapter = adapter
        list.emptyView = findViewById(R.id.empty)
        findViewById<Button>(R.id.find).setOnClickListener { findTvs() }
        findViewById<Button>(R.id.add).setOnClickListener { addByIp() }
        refresh()
    }

    private fun refresh() {
        tvs = TvStore.load(this)
        adapter.notifyDataSetChanged()
    }

    private inner class TvAdapter : BaseAdapter() {
        override fun getCount() = tvs.size
        override fun getItem(position: Int) = tvs[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_tv, parent, false)
            val tv = tvs[position]
            view.findViewById<TextView>(R.id.name).text = tv.name
            view.findViewById<TextView>(R.id.host).text = tv.host
            view.findViewById<TextView>(R.id.status).apply {
                text = if (tv.paired) "Paired" else "Not paired"
                val bg = if (tv.paired) M.attr.colorPrimaryContainer else M.attr.colorErrorContainer
                val fg = if (tv.paired) M.attr.colorOnPrimaryContainer else M.attr.colorOnErrorContainer
                backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, bg))
                setTextColor(MaterialColors.getColor(this, fg))
            }
            view.findViewById<View>(R.id.card).setOnClickListener { showActions(tv) }
            return view
        }
    }

    private fun showActions(tv: Tv) {
        MaterialAlertDialogBuilder(this)
            .setTitle(tv.name)
            .setItems(arrayOf("Pair", "Test connection", "Rename", "Remove")) { _, which ->
                when (which) {
                    0 -> pair(tv)
                    1 -> Remote.connect(this, tv) { status -> runOnUiThread { message(status) } }
                    2 -> rename(tv)
                    3 -> {
                        TvStore.save(this, tvs - tv)
                        refresh()
                    }
                }
            }
            .show()
    }

    // ------------------------------------------------------------------ adding TVs

    private fun addByIp() {
        lateinit var name: EditText
        lateinit var ip: EditText
        val form = form {
            name = field("Name, e.g. Living room")
            ip = field("IP address, e.g. 192.168.1.50").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Add a TV")
            .setMessage("You'll find the IP address in the TV's network settings.")
            .setView(form)
            .setPositiveButton("Add") { _, _ ->
                val host = ip.text.toString().trim()
                if (host.isNotEmpty()) add(name.text.toString().trim().ifEmpty { host }, host)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // Android TVs announce themselves on the local network as _androidtvremote2._tcp
    private fun findTvs() {
        val nsd = getSystemService(NsdManager::class.java)
        val found = mutableListOf<NsdServiceInfo>()
        val names = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) = runOnUiThread {
                if (found.none { it.serviceName == info.serviceName }) {
                    found += info
                    names.add(info.serviceName)
                }
            }

            override fun onStartDiscoveryFailed(type: String, code: Int) = runOnUiThread { message("Search failed ($code)") }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        nsd.discoverServices("_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, listener)

        val list = ListView(this).apply { adapter = names }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearProgressIndicator(context).apply {
                isIndeterminate = true
                setPadding(dp(24), 0, dp(24), 0)
            })
            addView(TextView(context).apply {
                text = "Make sure the TV is on and on the same Wi-Fi as this phone."
                setTextAppearance(M.style.TextAppearance_Material3_BodyMedium)
                setPadding(dp(24), dp(12), dp(24), dp(4))
            })
            addView(list)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Searching for TVs…")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { runCatching { nsd.stopServiceDiscovery(listener) } }
            .show()
        list.setOnItemClickListener { _, _, which, _ ->
            dialog.dismiss()
            resolve(nsd, found[which])
        }
    }

    @Suppress("DEPRECATION")
    private fun resolve(nsd: NsdManager, info: NsdServiceInfo) {
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onServiceResolved(resolved: NsdServiceInfo) = runOnUiThread {
                val host = resolved.host?.hostAddress
                if (host == null) message("Couldn't get the TV's address") else add(resolved.serviceName, host)
            }

            override fun onResolveFailed(info: NsdServiceInfo, code: Int) = runOnUiThread {
                message("Couldn't get the TV's address ($code)")
            }
        })
    }

    private fun add(name: String, host: String) {
        val tv = Tv(UUID.randomUUID().toString(), name, host)
        TvStore.save(this, tvs + tv)
        refresh()
        pair(tv)
    }

    private fun rename(tv: Tv) {
        lateinit var input: EditText
        val form = form { input = field("Name", tv.name) }
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename TV")
            .setView(form)
            .setPositiveButton("Save") { _, _ ->
                TvStore.update(this, tv.copy(name = input.text.toString().trim().ifEmpty { tv.name }))
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------ pairing

    private fun pair(tv: Tv) {
        val progress = progressDialog("Connecting to ${tv.name}…")
        thread {
            val pairing = Pairing(this, tv.host)
            try {
                pairing.start()
                runOnUiThread {
                    progress.dismiss()
                    askForCode(tv, pairing)
                }
            } catch (e: Exception) {
                pairing.close()
                runOnUiThread {
                    progress.dismiss()
                    showError("Couldn't start pairing", e)
                }
            }
        }
    }

    private fun askForCode(tv: Tv, pairing: Pairing) {
        lateinit var input: EditText
        val form = form {
            input = field("Code").apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                filters = arrayOf(InputFilter.LengthFilter(6), InputFilter.AllCaps())
                typeface = Typeface.MONOSPACE
                textSize = 24f
                letterSpacing = 0.3f
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Pair with ${tv.name}")
            .setMessage("Type the 6 character code shown on the TV.")
            .setView(form)
            .setCancelable(false)
            .setPositiveButton("Pair") { _, _ -> finishPairing(tv, pairing, input.text.toString()) }
            .setNegativeButton("Cancel") { _, _ -> thread { pairing.close() } }
            .show()
    }

    private fun finishPairing(tv: Tv, pairing: Pairing, code: String) {
        thread {
            try {
                pairing.finish(code)
                pairing.close()
                TvStore.update(this, tv.copy(paired = true))
                runOnUiThread {
                    refresh()
                    message("Paired with ${tv.name}")
                }
            } catch (e: WrongCodeException) {
                runOnUiThread {
                    message("${e.message}. Try again.")
                    askForCode(tv, pairing)
                }
            } catch (e: Exception) {
                pairing.close()
                runOnUiThread { showError("Pairing failed", e) }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun form(build: LinearLayout.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(4), dp(24), 0)
        build()
    }

    private fun LinearLayout.field(hint: String, text: String = ""): EditText {
        val layout = layoutInflater.inflate(R.layout.field, this, false) as TextInputLayout
        layout.hint = hint
        addView(layout)
        return layout.editText!!.apply { setText(text) }
    }

    private fun progressDialog(text: String): AlertDialog {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            addView(CircularProgressIndicator(context).apply { isIndeterminate = true })
            addView(TextView(context).apply {
                this.text = text
                setTextAppearance(M.style.TextAppearance_Material3_BodyLarge)
                setPadding(dp(20), 0, 0, 0)
            })
        }
        return MaterialAlertDialogBuilder(this).setView(content).setCancelable(false).show()
    }

    private fun showError(title: String, e: Exception) {
        val message = when (e) {
            is ConnectException, is NoRouteToHostException, is SocketTimeoutException, is UnknownHostException ->
                "Can't reach the TV. Check it's on and on the same Wi-Fi as this phone."
            else -> e.message ?: e.toString()
        }
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show()
    }

    private fun message(text: String) {
        Snackbar.make(findViewById(R.id.root), text, Snackbar.LENGTH_LONG).setAnchorView(R.id.buttons).show()
    }
}
