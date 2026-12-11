package com.example.swipehome

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import org.json.JSONArray
import org.json.JSONObject

/** One fullscreen page: either an app shortcut or a hosted widget. */
data class PageItem(val type: String, val value: String, val widgetId: Int = -1)

class MainActivity : AppCompatActivity() {

    companion object {
        const val REQ_BIND = 1
        const val REQ_CONFIG = 2
        const val HOST_ID = 1024
    }

    private lateinit var host: AppWidgetHost
    private lateinit var awm: AppWidgetManager
    private lateinit var pager: ViewPager2
    private lateinit var counter: TextView
    private lateinit var empty: TextView
    private lateinit var adapter: PagesAdapter
    private val pages = mutableListOf<PageItem>()
    private var pendingWidgetId = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        host = AppWidgetHost(applicationContext, HOST_ID)
        awm = AppWidgetManager.getInstance(this)
        loadPages()

        val root = FrameLayout(this)
        pager = ViewPager2(this)
        adapter = PagesAdapter()
        pager.adapter = adapter
        pager.offscreenPageLimit = 1
        root.addView(pager, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        empty = TextView(this).apply {
            text = "No pages yet.\nTap ⋮ (top right) to add an app or widget."
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            setShadowLayer(8f, 0f, 0f, Color.BLACK)
        }
        root.addView(empty, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        counter = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
        }
        root.addView(counter, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(16)
        })

        val menu = TextView(this).apply {
            text = "⋮"
            setTextColor(Color.WHITE)
            textSize = 26f
            gravity = Gravity.CENTER
            setBackgroundColor(Color.argb(70, 0, 0, 0))
            setOnClickListener { showMenu() }
        }
        root.addView(menu, FrameLayout.LayoutParams(dp(44), dp(44)).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = dp(36)
            marginEnd = dp(8)
        })

        setContentView(root)

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) = refreshChrome()
        })
        refreshChrome()
        hideSystemBars()
    }

    override fun onStart() { super.onStart(); host.startListening() }
    override fun onStop() { super.onStop(); host.stopListening() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // Pressing Home while already on the launcher jumps back to page 1.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_MAIN) pager.setCurrentItem(0, true)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() { /* a launcher doesn't close on back */ }

    private fun hideSystemBars() {
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.hide(WindowInsetsCompat.Type.systemBars())
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun refreshChrome() {
        empty.visibility = if (pages.isEmpty()) View.VISIBLE else View.GONE
        counter.text = if (pages.isEmpty()) "" else "${pager.currentItem + 1} / ${pages.size}"
    }

    // ---------- persistence ----------
    private fun loadPages() {
        pages.clear()
        val raw = getSharedPreferences("pages", MODE_PRIVATE).getString("list", "[]")
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            pages.add(PageItem(o.getString("t"), o.getString("v"), o.optInt("w", -1)))
        }
    }

    private fun savePages() {
        val arr = JSONArray()
        pages.forEach {
            arr.put(JSONObject().put("t", it.type).put("v", it.value).put("w", it.widgetId))
        }
        getSharedPreferences("pages", MODE_PRIVATE).edit().putString("list", arr.toString()).apply()
    }

    private fun addPage(p: PageItem) {
        pages.add(p)
        savePages()
        adapter.notifyItemInserted(pages.size - 1)
        pager.setCurrentItem(pages.size - 1, true)
        refreshChrome()
    }

    private fun removeCurrent() {
        if (pages.isEmpty()) return
        val i = pager.currentItem
        val p = pages.removeAt(i)
        if (p.widgetId != -1) host.deleteAppWidgetId(p.widgetId)
        savePages()
        adapter.notifyItemRemoved(i)
        refreshChrome()
    }

    // ---------- menu ----------
    private fun showMenu() {
        val items = arrayOf("Add app page", "Add widget page", "Remove this page", "Set as default home / wallpaper help")
        AlertDialog.Builder(this).setItems(items) { _, which ->
            when (which) {
                0 -> pickApp()
                1 -> pickWidget()
                2 -> removeCurrent()
                3 -> startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS))
            }
        }.show()
    }

    private fun pickApp() {
        val pm = packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(q, 0)
            .filter { it.activityInfo.packageName != packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
        val labels = apps.map { it.loadLabel(pm).toString() }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Add app").setItems(labels) { _, i ->
            addPage(PageItem("app", apps[i].activityInfo.packageName))
        }.show()
    }

    private fun pickWidget() {
        val pm = packageManager
        val providers = awm.installedProviders.sortedBy { it.loadLabel(pm).lowercase() }
        val labels = providers.map { "${it.loadLabel(pm)}  (${it.provider.packageName})" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Add widget").setItems(labels) { _, i ->
            bindWidget(providers[i])
        }.show()
    }

    private fun bindWidget(info: AppWidgetProviderInfo) {
        val id = host.allocateAppWidgetId()
        pendingWidgetId = id
        if (awm.bindAppWidgetIdIfAllowed(id, info.provider)) {
            configureOrFinish(id)
        } else {
            val i = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_BIND)
        }
    }

    private fun configureOrFinish(id: Int) {
        val info = awm.getAppWidgetInfo(id)
        if (info?.configure != null) {
            host.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null)
        } else {
            addPage(PageItem("widget", info?.provider?.flattenToString() ?: "", id))
            pendingWidgetId = -1
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val id = data?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingWidgetId) ?: pendingWidgetId
        when (requestCode) {
            REQ_BIND ->
                if (resultCode == Activity.RESULT_OK) configureOrFinish(id)
                else { host.deleteAppWidgetId(id); pendingWidgetId = -1 }
            REQ_CONFIG ->
                if (resultCode == Activity.RESULT_OK) {
                    val info = awm.getAppWidgetInfo(id)
                    addPage(PageItem("widget", info?.provider?.flattenToString() ?: "", id))
                    pendingWidgetId = -1
                } else { host.deleteAppWidgetId(id); pendingWidgetId = -1 }
        }
    }

    // ---------- pages ----------
    inner class PagesAdapter : RecyclerView.Adapter<PagesAdapter.VH>() {
        inner class VH(val box: FrameLayout) : RecyclerView.ViewHolder(box)

        override fun getItemCount() = pages.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val box = FrameLayout(parent.context)
            box.layoutParams = ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            return VH(box)
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            h.box.removeAllViews()
            val p = pages[position]
            if (p.type == "widget") bindWidgetPage(h.box, p) else bindAppPage(h.box, p)
        }

        private fun bindWidgetPage(box: FrameLayout, p: PageItem) {
            val info = awm.getAppWidgetInfo(p.widgetId) ?: return
            val hv: AppWidgetHostView = host.createView(applicationContext, p.widgetId, info)
            hv.setAppWidget(p.widgetId, info)
            box.addView(hv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            box.post {
                val w = (box.width / resources.displayMetrics.density).toInt()
                val hgt = (box.height / resources.displayMetrics.density).toInt()
                hv.updateAppWidgetSize(null, w, hgt, w, hgt)
            }
        }

        private fun bindAppPage(box: FrameLayout, p: PageItem) {
            val pm = packageManager
            val col = LinearLayout(box.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            val icon = ImageView(box.context)
            val label = TextView(box.context).apply {
                setTextColor(Color.WHITE); textSize = 22f; gravity = Gravity.CENTER
                setShadowLayer(8f, 0f, 0f, Color.BLACK)
            }
            try {
                icon.setImageDrawable(pm.getApplicationIcon(p.value))
                label.text = pm.getApplicationLabel(pm.getApplicationInfo(p.value, 0))
            } catch (e: Exception) { label.text = "App not installed" }
            col.addView(icon, LinearLayout.LayoutParams(dp(160), dp(160)))
            col.addView(label, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            val hint = TextView(box.context).apply {
                text = "tap to open"; setTextColor(Color.LTGRAY); textSize = 13f; gravity = Gravity.CENTER
            }
            col.addView(hint)
            box.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            box.setOnClickListener {
                pm.getLaunchIntentForPackage(p.value)?.let { startActivity(it) }
            }
        }
    }
}
