package cz.santa36low.doprava

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Bitmap
import android.graphics.Matrix
import android.content.Intent
import android.location.Location
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import android.os.Looper
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.firebase.firestore.FirebaseFirestore
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.Marker
import org.maplibre.android.annotations.Polyline
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.annotations.IconFactory
import java.util.Locale
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class NavigationActivity : Activity() {
    companion object {
        private const val VALHALLA_ROUTE_URL = "https://valhalla1.openstreetmap.de/route"
        private const val VALHALLA_CLIENT_ID = "github.com/Santa36low/DOPRAVA"
        private val ROUTING_REQUEST_LOCK = Any()
        private var lastRoutingRequestAt = 0L
    }

    private data class NavManeuver(val instruction: String, val endPointIndex: Int)

    private lateinit var mapView: MapView
    private lateinit var rootLayout: FrameLayout
    private var searchScreen: View? = null
    private var selectedSearchDestination: String = ""
    private lateinit var startInput: EditText
    private lateinit var destinationInput: EditText
    private lateinit var stopsContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var previewButton: Button
    private lateinit var navigateButton: Button
    private lateinit var progress: ProgressBar
    private lateinit var guidanceText: TextView
    private lateinit var nextGuidanceText: TextView
    private lateinit var maneuverIcon: TextView
    private lateinit var locationArrow: View
    private var gpsMarker: Marker? = null
    private var routePolyline: Polyline? = null
    private lateinit var tripSummaryText: TextView
    private lateinit var tripDetailsText: TextView
    private lateinit var currentSpeedText: TextView
    private lateinit var speedLimitText: TextView
    private lateinit var navigationSearchViews: List<View>
    private lateinit var navigationBottom: LinearLayout
    private lateinit var navigationStatus: TextView
    private lateinit var navigationStartButton: Button
    private lateinit var navigationSpeedPanel: LinearLayout
    private var lastSpeedLimitLookupAt = 0L
    private var lastSpeedLimitLocation: Pair<Double, Double>? = null
    private var routeDistanceKm = 0.0
    private var routeDurationMinutes = 0
    private var startAfterRoute = false
    private val stopInputs = mutableListOf<EditText>()
    private var currentLocation: Location? = null
    private var vehicleHeight = 0.0
    private var vehicleWidth = 0.0
    private var vehicleWeight = 0.0
    private var routePoints: List<LatLng> = emptyList()
    private var mapReady = false
    private var routeSummary = ""
    private var navigationStarted = false
    private var maneuvers: List<NavManeuver> = emptyList()
    private var isRecalculating = false
    private var lastRerouteAt = 0L
    private var currentManeuverIndex = 0
    private var locationCallback: LocationCallback? = null
    private var navigation3D = false
    private var pendingOcrInput: EditText? = null
    private val OCR_GALLERY_REQUEST = 7401
    private val OCR_CAMERA_REQUEST = 7402

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        buildLayout()
        restoreSavedNavigation()
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { map ->
            // Vector map podklad je ostrejsi pri priblizovani a nezavisi na Mapbox raster tiles.
            map.setStyle("https://tiles.openfreemap.org/styles/bright") {
                mapReady = true
                map.uiSettings.isLogoEnabled = true
                map.uiSettings.isCompassEnabled = true
                drawRoute()
                currentLocation?.let {
                    map.animateCamera(CameraUpdateFactory.newLatLngZoom(
                        LatLng(it.latitude, it.longitude), if (navigationStarted) 16.5 else 13.0
                    ))
                    updateGpsMarker(it)
                }
                if (navigationStarted && routePoints.size >= 2) startNavigationMode()
            }
        }
        loadSelectedVehicle()
        locateUser()
    }

    private fun buildLayout() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(12, 20, 32)) }
        rootLayout = root
        mapView = MapView(this)
        root.addView(mapView, FrameLayout.LayoutParams(-1, -1))

        fun panel(background: Int = Color.rgb(19, 30, 47)): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14, 12, 14, 12)
                setBackgroundColor(background)
                elevation = 12f
            }

        fun label(text: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            }

        val white = Color.WHITE
        val muted = Color.rgb(174, 190, 210)
        val blue = Color.rgb(35, 126, 238)
        val top = panel()
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(label("", 15f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        titleRow.addView(Button(this).apply {
            text = "×"
            textSize = 22f
            setTextColor(white)
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { finish() }
        })
        top.addView(titleRow)
        guidanceText = label("", 30f, white, true).apply {
            gravity = Gravity.CENTER
            setPadding(16, 12, 16, 4)
            setShadowLayer(3f, 0f, 2f, Color.BLACK)
            setBackgroundColor(Color.TRANSPARENT)
        }
        nextGuidanceText = label("", 23f, white, true).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(8, 2, 8, 12)
            setLineSpacing(2f, 1.05f)
            setShadowLayer(3f, 0f, 2f, Color.BLACK)
            visibility = View.GONE
        }
        maneuverIcon = label("↑", 48f, white, true).apply {
            gravity = Gravity.CENTER
            setShadowLayer(3f, 0f, 2f, Color.BLACK)
            minWidth = (64 * resources.displayMetrics.density).toInt()
        }
        val guidanceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        guidanceRow.addView(maneuverIcon, LinearLayout.LayoutParams((72 * resources.displayMetrics.density).toInt(), -2))
        val guidanceColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        guidanceColumn.addView(guidanceText, LinearLayout.LayoutParams(-1, -2))
        guidanceColumn.addView(nextGuidanceText, LinearLayout.LayoutParams(-1, -2))
        guidanceRow.addView(guidanceColumn, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(guidanceRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 4 })

        destinationInput = field("Kam jedeme? Adresa, město nebo firma").apply {
            textSize = 16f
            setSingleLine(true)
            setTextColor(white)
            setHintTextColor(muted)
            setPadding(14, 10, 14, 10)
            setBackgroundColor(Color.rgb(37, 52, 73))
        }
        top.addView(destinationInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 8 })

        val categories = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf("⛽ Palivo", "P Parkování", "☕ Odpočívadla", "🍴 Jídlo").forEach { text ->
            categories.addView(Button(this).apply {
                this.text = text
                textSize = 11f
                isAllCaps = false
                setTextColor(white)
                setBackgroundColor(Color.rgb(42, 59, 82))
                setOnClickListener { searchPlacesAlongRoute() }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = 4 })
        }
        top.addView(categories)

        val planner = panel(Color.rgb(27, 41, 61)).apply { visibility = View.GONE }
        startInput = field("Odkud – prázdné = moje poloha").apply {
            setTextColor(white); setHintTextColor(muted); setBackgroundColor(Color.rgb(42, 58, 80))
        }
        planner.addView(startInput)
        stopsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        planner.addView(stopsContainer)
        val plannerActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        plannerActions.addView(Button(this).apply {
            text = "+ Zastávka"; isAllCaps = false
            setOnClickListener { addStopField() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        plannerActions.addView(Button(this).apply {
            text = "☆ Uložit cíl"; isAllCaps = false
            setOnClickListener { saveFavoriteDestination() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        planner.addView(plannerActions)
        planner.addView(Button(this).apply {
            text = "Oblíbené a nedávné"; isAllCaps = false
            setOnClickListener { showSavedPlaces() }
        })
        top.addView(planner)

        val planRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        planRow.addView(Button(this).apply {
            text = "Plánovat"; isAllCaps = false
            setTextColor(white); setBackgroundColor(blue)
            setOnClickListener {
                planner.visibility = if (planner.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        previewButton = Button(this).apply {
            text = "Najít trasu"; isAllCaps = false
            setTextColor(white); setBackgroundColor(blue)
            setOnClickListener { calculateRoute() }
        }
        planRow.addView(previewButton, LinearLayout.LayoutParams(0, -2, 1f))
        progress = ProgressBar(this).apply { visibility = View.GONE }
        planRow.addView(progress, LinearLayout.LayoutParams(38, 38))
        top.addView(planRow)
        navigationSearchViews = listOf(titleRow, destinationInput, categories, planner, planRow)
        navigationSearchViews.forEach { it.visibility = View.GONE }
        val topParams = FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
            setMargins(0, 0, 0, 0)
        }
        root.addView(top, topParams)

        val cameraControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 8)
            setBackgroundColor(Color.rgb(19, 30, 47))
        }
        fun cameraModeButton(caption: String, onTap: () -> Unit) = Button(this).apply {
            text = caption
            textSize = 17f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setBackgroundColor(Color.rgb(35, 126, 238))
            minWidth = (76 * resources.displayMetrics.density).toInt()
            minHeight = (64 * resources.displayMetrics.density).toInt()
            setPadding(12, 10, 12, 10)
            contentDescription = if (caption == "3D") "Přepnout na 3D mapu" else "Přepnout na 2D mapu"
            setOnClickListener { onTap() }
        }
        val controlGap = (10 * resources.displayMetrics.density).toInt()
        cameraControls.addView(cameraModeButton("3D") { setNavigationCamera(true) },
            LinearLayout.LayoutParams((76 * resources.displayMetrics.density).toInt(), (64 * resources.displayMetrics.density).toInt()).apply { bottomMargin = controlGap })
        cameraControls.addView(cameraModeButton("2D") { setNavigationCamera(false) },
            LinearLayout.LayoutParams((76 * resources.displayMetrics.density).toInt(), (64 * resources.displayMetrics.density).toInt()).apply { bottomMargin = controlGap })
        val recenterButton = object : View(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 3.5f
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val cx = width / 2f
                val cy = height / 2f
                val radius = width * 0.22f
                canvas.drawCircle(cx, cy, radius, paint)
                canvas.drawCircle(cx, cy, radius * 0.28f, paint)
                canvas.drawLine(cx, cy - radius - 7f, cx, cy - radius * 0.45f, paint)
                canvas.drawLine(cx, cy + radius * 0.45f, cx, cy + radius + 7f, paint)
                canvas.drawLine(cx - radius - 7f, cy, cx - radius * 0.45f, cy, paint)
                canvas.drawLine(cx + radius * 0.45f, cy, cx + radius + 7f, cy, paint)
            }
        }.apply {
            contentDescription = "Vycentrovat mapu na moji polohu"
            isClickable = true
            isFocusable = true
            setPadding(12, 12, 12, 12)
            setOnClickListener { recenterOnUser() }
        }
        cameraControls.addView(recenterButton, LinearLayout.LayoutParams(
            (64 * resources.displayMetrics.density).toInt(),
            (64 * resources.displayMetrics.density).toInt()
        ))
        root.addView(cameraControls, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL).apply {
            setMargins(12, 0, 0, 0)
        })

        val bottom = panel(Color.WHITE).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 10, 12, 10)
        }
        navigationBottom = bottom
        statusText = label("Zjišťuji polohu a načítám vybrané vozidlo…", 12f, muted)
        navigationStatus = statusText
        statusText.visibility = View.GONE
        bottom.addView(statusText)
        val searchButton = object : View(this) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(45, 55, 68)
                style = Paint.Style.STROKE
                strokeWidth = 9f
                strokeCap = Paint.Cap.ROUND
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val cx = width * 0.40f
                val cy = height * 0.40f
                canvas.drawCircle(cx, cy, width * 0.29f, paint)
                canvas.drawLine(cx + width * 0.21f, cy + width * 0.21f,
                    cx + width * 0.48f, cy + width * 0.48f, paint)
            }
        }.apply {
            contentDescription = "Vyhledat místo"
            isClickable = true
            isFocusable = true
            setBackgroundColor(Color.rgb(242, 244, 247))
            setOnClickListener { showDestinationSearch() }
        }
        bottom.addView(searchButton, LinearLayout.LayoutParams(
            (92 * resources.displayMetrics.density).toInt(),
            (92 * resources.displayMetrics.density).toInt()
        ))
        val summaryColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        tripSummaryText = label("—:—", 27f, Color.rgb(25, 28, 33), true).apply { gravity = Gravity.CENTER }
        summaryColumn.addView(tripSummaryText)
        tripDetailsText = label("— h  •  — km", 18f, Color.rgb(55, 60, 68)).apply { gravity = Gravity.CENTER }
        summaryColumn.addView(tripDetailsText)
        bottom.addView(summaryColumn, LinearLayout.LayoutParams(0, -2, 1f))
        navigateButton = Button(this).apply {
            text = "ZAHÁJIT NAVIGACI"
            isEnabled = false
            isAllCaps = false
            textSize = 16f
            setTextColor(white)
            setBackgroundColor(blue)
            setOnClickListener { startNavigationMode() }
        }
        navigationStartButton = navigateButton
        navigateButton.visibility = View.GONE
        bottom.addView(navigateButton, LinearLayout.LayoutParams(-1, -2))
        val bottomParams = FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(12, 0, 12, 12)
        }
        root.addView(bottom, bottomParams)
        val speedPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(12, 8, 12, 8)
            setBackgroundColor(Color.rgb(13, 23, 38))
            elevation = 14f
        }
        val currentSpeedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 2, 8, 2)
        }
        currentSpeedText = label("0", 34f, white, true)
        currentSpeedBox.addView(currentSpeedText)
        speedPanel.addView(currentSpeedBox, LinearLayout.LayoutParams(76, -2))
        speedPanel.addView(View(this).apply { setBackgroundColor(Color.rgb(74, 91, 112)) },
            LinearLayout.LayoutParams(1, 42).apply { leftMargin = 8; rightMargin = 8 })
        val limitBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 2, 8, 2)
        }
        speedLimitText = label("--", 32f, Color.rgb(255, 215, 65), true)
        limitBox.addView(speedLimitText)
        speedPanel.addView(limitBox, LinearLayout.LayoutParams(76, -2))
        navigationSpeedPanel = speedPanel
        root.addView(speedPanel, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = 16
            bottomMargin = 220
        })
        val speedPanelRef = speedPanel
        bottom.post {
            val lp = speedPanelRef.layoutParams as FrameLayout.LayoutParams
            val bottomLp = bottom.layoutParams as FrameLayout.LayoutParams
            lp.bottomMargin = bottom.height + bottomLp.bottomMargin + 14
            lp.leftMargin = bottomLp.leftMargin + 12
            speedPanelRef.layoutParams = lp
        }
        bottom.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val lp = speedPanelRef.layoutParams as FrameLayout.LayoutParams
            val bottomLp = bottom.layoutParams as FrameLayout.LayoutParams
            lp.bottomMargin = bottom.height + bottomLp.bottomMargin + 14
            lp.leftMargin = bottomLp.leftMargin + 12
            speedPanelRef.layoutParams = lp
        }
        // GPS značka je geograficky ukotvená v mapě. Posun mapy ji proto posouvá
        // po obrazovce, ale její zeměpisná poloha se mění pouze z GPS aktualizací.
        locationArrow = View(this).apply { visibility = View.GONE }
        setContentView(root)
    }

    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText
        isSingleLine = true
        textSize = 15f
        setPadding(10, 7, 10, 7)
    }

    private data class NearbyPlace(val name: String, val category: String, val latitude: Double, val longitude: Double, val distanceMeters: Float)

    private fun searchPlacesAlongRoute() {
        val origin = currentLocation
        if (origin == null && routePoints.isEmpty()) {
            Toast.makeText(this, "Nejdříve zjisti polohu nebo naplánuj trasu.", Toast.LENGTH_LONG).show()
            locateUser()
            return
        }
        val reference = if (routePoints.isNotEmpty() && origin != null) {
            routePoints.minByOrNull { point ->
                val result = FloatArray(1)
                Location.distanceBetween(origin.latitude, origin.longitude, point.latitude, point.longitude, result)
                result[0]
            } ?: LatLng(origin.latitude, origin.longitude)
        } else if (origin != null) LatLng(origin.latitude, origin.longitude) else routePoints.first()
        statusText.text = "Vyhledávám čerpací stanice, odpočívadla a parkoviště v okolí trasy…"
        thread {
            try {
                val query = """
                    [out:json][timeout:25];
                    (
                      node(around:3500,${reference.latitude},${reference.longitude})[amenity=fuel];
                      way(around:3500,${reference.latitude},${reference.longitude})[amenity=fuel];
                      node(around:3500,${reference.latitude},${reference.longitude})[amenity=parking];
                      way(around:3500,${reference.latitude},${reference.longitude})[amenity=parking];
                      node(around:3500,${reference.latitude},${reference.longitude})[highway=services];
                      way(around:3500,${reference.latitude},${reference.longitude})[highway=services];
                      node(around:3500,${reference.latitude},${reference.longitude})[amenity=restaurant];
                      way(around:3500,${reference.latitude},${reference.longitude})[amenity=restaurant];
                      node(around:3500,${reference.latitude},${reference.longitude})[hgv=yes];
                      way(around:3500,${reference.latitude},${reference.longitude})[hgv=yes];
                    );
                    out center tags;
                """.trimIndent()
                val connection = URL("https://overpass-api.de/api/interpreter").openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.connectTimeout = 15000
                connection.readTimeout = 35000
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                connection.setRequestProperty("User-Agent", "Doprava-Android/1.0 (cz.santa36low.doprava)")
                try {
                    val payload = "data=" + URLEncoder.encode(query, "UTF-8")
                    connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    val code = connection.responseCode
                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                    val body = stream.bufferedReader().use { it.readText() }
                    if (code !in 200..299) throw IllegalStateException("Vyhledávání míst vrátilo chybu $code.")
                    val elements = JSONObject(body).optJSONArray("elements") ?: JSONArray()
                    val places = ArrayList<NearbyPlace>()
                    for (i in 0 until elements.length()) {
                        val item = elements.getJSONObject(i)
                        val tags = item.optJSONObject("tags") ?: JSONObject()
                        val lat = if (item.has("lat")) item.optDouble("lat") else item.optJSONObject("center")?.optDouble("lat") ?: continue
                        val lon = if (item.has("lon")) item.optDouble("lon") else item.optJSONObject("center")?.optDouble("lon") ?: continue
                        val amenity = tags.optString("amenity")
                        val category = when {
                            amenity == "fuel" -> "Čerpací stanice"
                            amenity == "parking" || tags.optString("hgv") == "yes" -> "Parkoviště / kamiony"
                            tags.optString("highway") == "services" -> "Odpočívadlo"
                            amenity == "restaurant" -> "Restaurace"
                            else -> "Místo na trase"
                        }
                        val name = tags.optString("name").ifBlank { category }
                        val distance = FloatArray(1)
                        Location.distanceBetween(reference.latitude, reference.longitude, lat, lon, distance)
                        places.add(NearbyPlace(name, category, lat, lon, distance[0]))
                    }
                    val sorted = places.distinctBy { "${it.latitude},${it.longitude}" }.sortedBy { it.distanceMeters }.take(30)
                    runOnUiThread {
                        statusText.text = if (sorted.isEmpty()) "V okolí nebyla nalezena žádná místa." else "Nalezeno míst: ${sorted.size}. Vyber místo a přidej ho jako zastávku."
                        showNearbyPlaces(sorted)
                    }
                } finally { connection.disconnect() }
            } catch (e: Exception) {
                runOnUiThread { statusText.text = "Místa se nepodařilo načíst: ${e.message ?: "chyba"}" }
            }
        }
    }

    private fun showNearbyPlaces(places: List<NearbyPlace>) {
        if (places.isEmpty()) {
            android.app.AlertDialog.Builder(this)
                .setTitle("Místa podél trasy")
                .setMessage("V okolí nebyla nalezena žádná místa. Zkus to znovu později.")
                .setPositiveButton("Zavřít", null)
                .show()
            return
        }
        val labels = places.map { place ->
            "${place.name}\n${place.category} • ${(place.distanceMeters / 1000f).let { "%.1f".format(java.util.Locale("cs", "CZ"), it) }} km"
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Místa v okolí – vyber zastávku")
            .setItems(labels.toTypedArray()) { _, which ->
                val place = places[which]
                addStopField()
                stopInputs.lastOrNull()?.setText("@${place.latitude},${place.longitude}")
                Toast.makeText(this, "${place.name} přidáno jako zastávka. Znovu zobraz trasu.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Zavřít", null)
            .show()
    }

    private fun savedPlaces() = getSharedPreferences("navigation_places", MODE_PRIVATE)

    private fun readPlaceList(key: String): MutableList<String> {
        val array = try { JSONArray(savedPlaces().getString(key, "[]")) } catch (_: Exception) { JSONArray() }
        return MutableList(array.length()) { index -> array.optString(index) }.filter { it.isNotBlank() }.toMutableList()
    }

    private fun writePlaceList(key: String, values: List<String>) {
        val array = JSONArray()
        values.distinct().take(12).forEach { array.put(it) }
        savedPlaces().edit().putString(key, array.toString()).apply()
    }

    private fun saveFavoriteDestination() {
        val destination = destinationInput.text.toString().trim()
        if (destination.isBlank()) {
            destinationInput.error = "Nejdříve zadej cíl"
            return
        }
        val favorites = readPlaceList("favorites")
        if (favorites.none { it.equals(destination, true) }) favorites.add(0, destination)
        writePlaceList("favorites", favorites)
        Toast.makeText(this, "Cíl uložený mezi oblíbené", Toast.LENGTH_SHORT).show()
    }

    private fun rememberRecentDestination(destination: String) {
        val recent = readPlaceList("recent")
        recent.removeAll { it.equals(destination, true) }
        recent.add(0, destination)
        writePlaceList("recent", recent)
    }

    private fun showSavedPlaces() {
        val favorites = readPlaceList("favorites")
        val recent = readPlaceList("recent")
        val all = (favorites.map { "★  $it" } + recent.filter { item -> favorites.none { it.equals(item, true) } }.map { "Nedávné: $it" })
        if (all.isEmpty()) {
            Toast.makeText(this, "Zatím nemáš uložená místa ani nedávné cíle.", Toast.LENGTH_SHORT).show()
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Oblíbené a nedávné cíle")
            .setItems(all.toTypedArray()) { _, which ->
                val selected = all[which].removePrefix("★  ").removePrefix("Nedávné: ")
                destinationInput.setText(selected)
                destinationInput.setSelection(destinationInput.text.length)
            }
            .setNegativeButton("Zavřít", null)
            .show()
    }

    private fun addStopField() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = field("Zastávka")
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Button(this).apply {
            text = "×"
            setOnClickListener {
                stopInputs.remove(input)
                stopsContainer.removeView(row)
            }
        })
        stopInputs.add(input)
        stopsContainer.addView(row)
    }

    private fun loadSelectedVehicle() {
        val userId = intent.getStringExtra("user_id")
        if (userId.isNullOrBlank()) {
            statusText.text = "Není přihlášený účet ani vybrané vozidlo. Trasa se vypočítá v režimu osobního auta."
            vehicleHeight = 0.0
            vehicleWidth = 0.0
            vehicleWeight = 0.0
            return
        }
        FirebaseFirestore.getInstance().collection("users").document(userId).collection("vehicles")
            .whereEqualTo("selected", true).limit(1).get()
            .addOnSuccessListener { result ->
                val doc = result.documents.firstOrNull()
                if (doc == null) {
                    vehicleHeight = 0.0
                    vehicleWidth = 0.0
                    vehicleWeight = 0.0
                    statusText.text = "Není vybrané vozidlo. Trasa se vypočítá bez kamionových omezení."
                    previewButton.isEnabled = true
                    return@addOnSuccessListener
                }
                vehicleHeight = doc.getDouble("heightMeters") ?: 0.0
                vehicleWidth = doc.getDouble("widthMeters") ?: 0.0
                vehicleWeight = doc.getDouble("weightTons") ?: 0.0
                val plate = doc.getString("plate").orEmpty()
                if (vehicleHeight <= 0 || vehicleWidth <= 0 || vehicleWeight <= 0) {
                    statusText.text = "Vozidlo $plate nemá kompletní parametry. Trasa se vypočítá bez kamionových omezení."
                    vehicleHeight = 0.0
                    vehicleWidth = 0.0
                    vehicleWeight = 0.0
                    previewButton.isEnabled = true
                } else {
                    statusText.text = "Vybrané vozidlo $plate • ${vehicleWeight} t • výška ${vehicleHeight} m • šířka ${vehicleWidth} m"
                    previewButton.isEnabled = true
                }
            }
            .addOnFailureListener { error ->
                statusText.text = "Vozidlo se nepodařilo načíst: ${error.localizedMessage ?: "chyba"}"
                previewButton.isEnabled = false
            }
    }

    private fun updateGpsMarker(location: Location) {
        if (!mapReady) return
        mapView.getMapAsync { map ->
            val position = LatLng(location.latitude, location.longitude)
            val size = 96
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0, 174, 239)
                style = Paint.Style.FILL
            }
            val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = 7f
            }
            val path = Path().apply {
                moveTo(size * 0.5f, size * 0.06f)
                lineTo(size * 0.88f, size * 0.88f)
                lineTo(size * 0.5f, size * 0.70f)
                lineTo(size * 0.12f, size * 0.88f)
                close()
            }
            canvas.drawPath(path, fill)
            canvas.drawPath(path, outline)

            val heading = if (navigationStarted) {
                navigationBearing(location, nearestRoutePointIndex(location))
            } else if (location.hasBearing()) {
                location.bearing
            } else {
                0f
            }
            // The marker bitmap stays screen-aligned, so compensate for the map's
            // camera rotation to keep the triangle pointing in the real travel direction.
            val screenRotation = (heading - map.cameraPosition.bearing.toFloat() + 360f) % 360f
            val matrix = Matrix().apply { postRotate(screenRotation, size / 2f, size / 2f) }
            val rotatedBitmap = Bitmap.createBitmap(bitmap, 0, 0, size, size, matrix, true)
            val icon = IconFactory.getInstance(this).fromBitmap(rotatedBitmap)

            gpsMarker?.let { map.removeMarker(it) }
            gpsMarker = map.addMarker(
                MarkerOptions()
                    .position(position)
                    .icon(icon)
                    .title("Moje poloha")
            )
            if (rotatedBitmap !== bitmap) rotatedBitmap.recycle()
            bitmap.recycle()
        }
    }

    private fun recenterOnUser() {
        val location = currentLocation
        if (location == null) {
            locateUser()
            return
        }
        if (!mapReady) return
        mapView.getMapAsync { map ->
            val camera = CameraPosition.Builder()
                .target(LatLng(location.latitude, location.longitude))
                .zoom(if (navigationStarted) 16.5 else 13.0)
                .bearing(if (navigationStarted) navigationBearing(location, nearestRoutePointIndex(location)).toDouble() else map.cameraPosition.bearing)
                .tilt(if (navigation3D) 50.0 else 0.0)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 650)
        }
    }

    private fun locateUser() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            statusText.text = "Povol aplikaci přístup k poloze v nastavení telefonu."
            return
        }
        val client = LocationServices.getFusedLocationProviderClient(this)
        val token = CancellationTokenSource()
        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, token.token)
            .addOnSuccessListener { location ->
                if (location != null) {
                    currentLocation = location
                    if (mapReady) mapView.getMapAsync { map ->
                        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), 13.0))
                        updateGpsMarker(location)
                    }
                    if (startInput.text.isNullOrBlank()) startInput.hint = "Odkud – moje poloha"
                    if (statusText.text.toString().startsWith("Zjišťuji")) statusText.text = "Poloha připravena. Zadej cíl a zobraz náhled trasy."
                } else {
                    client.lastLocation.addOnSuccessListener { last ->
                        currentLocation = last
                        if (last != null && mapReady) mapView.getMapAsync { updateGpsMarker(last) }
                        if (last == null) statusText.text = "Nepodařilo se získat polohu. Zkontroluj GPS."
                        else if (statusText.text.toString().startsWith("Zjišťuji")) statusText.text = "Poloha připravena. Zadej cíl a zobraz náhled trasy."
                    }
                }
            }
            .addOnFailureListener { error -> statusText.text = "Poloha není dostupná: ${error.localizedMessage ?: "chyba"}" }
    }

    private fun calculateRoute(forceCurrentStart: Boolean = false) {
        val destination = destinationInput.text.toString().trim()
        if (destination.isBlank()) {
            destinationInput.error = "Zadej cíl cesty"
            return
        }
        val startText = if (forceCurrentStart) "" else startInput.text.toString().trim()
        val stopTexts = stopInputs.map { it.text.toString().trim() }.filter { it.isNotBlank() }
        previewButton.isEnabled = false
        navigateButton.isEnabled = false
        progress.visibility = View.VISIBLE
        statusText.text = "Vyhledávám místa a plánuji trasu pro vybrané nákladní vozidlo…"
        thread {
            try {
                val locations = ArrayList<Pair<Double, Double>>()
                locations.add(if (startText.isBlank() || startText.equals("moje poloha", true)) {
                    val loc = currentLocation ?: throw IllegalStateException("Aktuální poloha není dostupná. Zadej start ručně.")
                    loc.latitude to loc.longitude
                } else geocode(startText))
                stopTexts.forEach { locations.add(geocode(it)) }
                locations.add(geocode(destination))
                val route = requestTruckRoute(locations)
                runOnUiThread {
                    routePoints = route.first
                    rememberRecentDestination(destination)
                    routeSummary = route.second
                    maneuvers = route.third
                    val summaryMatch = Regex("([0-9]+[,.]?[0-9]*) km.*?([0-9]+) min").find(routeSummary)
                    routeDistanceKm = summaryMatch?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                    routeDurationMinutes = summaryMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
                    updateTripSummary()
                    currentManeuverIndex = 0
                    if (!forceCurrentStart) navigationStarted = false
                    isRecalculating = false
                    persistSavedNavigation()
                    statusText.text = if (forceCurrentStart && navigationStarted) "Trasa byla automaticky přepočítána." else routeSummary + " • Zkontroluj trasu a stiskni Navigovat."
                    previewButton.isEnabled = true
                    navigateButton.isEnabled = true
                    navigateButton.text = if (navigationStarted) "Ukončit navigaci" else "Navigovat"
                    progress.visibility = View.GONE
                    if (mapReady) drawRoute()
                    if (startAfterRoute) {
                        startAfterRoute = false
                        startNavigationMode()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    isRecalculating = false
                    statusText.text = "Trasu se nepodařilo vypočítat: ${e.message ?: "neznámá chyba"}"
                    previewButton.isEnabled = true
                    progress.visibility = View.GONE
                }
            }
        }
    }

    private fun startNavigationMode() {
        if (routePoints.isEmpty()) return
        navigationStarted = true
        persistSavedNavigation()
        navigateButton.visibility = View.GONE
        navigationSearchViews.forEach { it.visibility = View.GONE }
        navigationStatus.visibility = View.GONE
        navigationStartButton.visibility = View.GONE
        navigationBottom.setBackgroundColor(Color.WHITE)
        navigationBottom.setPadding(12, 10, 12, 10)
        tripSummaryText.setTextColor(Color.rgb(25, 28, 33))
        nextGuidanceText.visibility = View.VISIBLE
        navigationSpeedPanel.visibility = View.VISIBLE
        locationArrow.visibility = View.GONE
        setNavigationCamera(false)
        if (mapReady) drawRoute()
        navigateButton.text = "Ukončit navigaci"
        navigateButton.isEnabled = true
        navigateButton.setOnClickListener {
            stopNavigationUpdates()
            navigationStarted = false
            clearSavedNavigation()
            navigateButton.visibility = View.VISIBLE
            navigationSearchViews.forEach { it.visibility = View.GONE }
            navigationStatus.visibility = View.GONE
            navigationStartButton.visibility = View.VISIBLE
            navigationBottom.setBackgroundColor(Color.rgb(13, 23, 38))
            tripSummaryText.setTextColor(Color.WHITE)
            nextGuidanceText.visibility = View.GONE
            locationArrow.visibility = View.GONE
            if (mapReady) drawRoute()
            navigateButton.text = "Navigovat"
            navigateButton.isEnabled = true
            guidanceText.text = "Navigace byla ukončena."
            statusText.text = routeSummary
        }
        statusText.text = "Navigace je aktivní • sleduji tvoji polohu a trasu."
        updateGuidance(currentLocation)
        startNavigationUpdates()
    }

    private fun startNavigationUpdates() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            statusText.text = "Pro navigování povol přístup k poloze."
            return
        }
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2500L)
            .setMinUpdateDistanceMeters(5f)
            .build()
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
                currentLocation = location
                if (navigationStarted) persistSavedNavigation()
                if (mapReady) updateGpsMarker(location)
                updateSpeedDisplay(location)
                if (!navigationStarted || routePoints.isEmpty()) return
                updateGuidance(location)
                if (mapReady) updateNavigationRouteLine(location)
                val distanceToRoute = distanceToRouteMeters(location)
                val now = System.currentTimeMillis()
                if (distanceToRoute > 100f && !isRecalculating && now - lastRerouteAt > 15000L) {
                    lastRerouteAt = now
                    isRecalculating = true
                    statusText.text = "Jsi mimo trasu (${distanceToRoute.roundToInt()} m). Přepočítávám…"
                    calculateRoute(forceCurrentStart = true)
                }
                if (mapReady) mapView.getMapAsync { map ->
                    val bearing = navigationBearing(location, nearestRoutePointIndex(location)).toDouble()
                    val camera = CameraPosition.Builder()
                        .target(LatLng(location.latitude, location.longitude))
                        .zoom(16.5)
                        .bearing(bearing)
                        .tilt(if (navigation3D) 50.0 else 0.0)
                        .build()
                    map.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 700)
                }
            }
        }
        LocationServices.getFusedLocationProviderClient(this)
            .requestLocationUpdates(request, locationCallback!!, Looper.getMainLooper())
    }

    private fun setNavigationCamera(enable3D: Boolean) {
        navigation3D = enable3D
        if (!mapReady) return
        val location = currentLocation
        mapView.getMapAsync { map ->
            val target = location?.let { LatLng(it.latitude, it.longitude) } ?: map.cameraPosition.target
            val bearing = if (navigationStarted && location != null) {
                navigationBearing(location, nearestRoutePointIndex(location)).toDouble()
            } else {
                map.cameraPosition.bearing
            }
            val camera = CameraPosition.Builder()
                .target(target)
                .zoom(if (navigationStarted) 16.5 else map.cameraPosition.zoom)
                .bearing(bearing)
                .tilt(if (enable3D) 50.0 else 0.0)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 500)
        }
    }

    private fun stopNavigationUpdates() {
        locationCallback?.let { LocationServices.getFusedLocationProviderClient(this).removeLocationUpdates(it) }
        locationCallback = null
    }

    private fun nearestRoutePointIndex(location: Location): Int {
        var bestIndex = 0
        var bestDistance = Float.MAX_VALUE
        routePoints.forEachIndexed { index, point ->
            val distance = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, point.latitude, point.longitude, distance)
            if (distance[0] < bestDistance) {
                bestDistance = distance[0]
                bestIndex = index
            }
        }
        return bestIndex
    }

    private fun navigationBearing(location: Location, nearestIndex: Int): Float {
        if (location.hasBearing() && (!location.hasSpeed() || location.speed > 1.2f)) return location.bearing
        val next = routePoints.getOrNull((nearestIndex + 1).coerceAtMost(routePoints.lastIndex))
            ?: routePoints.lastOrNull()
            ?: return if (location.hasBearing()) location.bearing else 0f
        val target = Location("route").apply {
            latitude = next.latitude
            longitude = next.longitude
        }
        return location.bearingTo(target).let { if (it < 0f) it + 360f else it }
    }

    private fun distanceToRouteMeters(location: Location): Float {
        var best = Float.MAX_VALUE
        routePoints.forEach { point ->
            val result = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, point.latitude, point.longitude, result)
            if (result[0] < best) best = result[0]
        }
        return best
    }

    private fun updateSpeedDisplay(location: Location) {
        if (!::currentSpeedText.isInitialized || !::speedLimitText.isInitialized) return
        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6f).roundToInt().coerceAtLeast(0) else 0
        currentSpeedText.text = speedKmh.toString()
        val now = System.currentTimeMillis()
        val previous = lastSpeedLimitLocation
        val movedEnough = previous == null || run {
            val distance = FloatArray(1)
            Location.distanceBetween(previous.first, previous.second, location.latitude, location.longitude, distance)
            distance[0] >= 60f
        }
        if (now - lastSpeedLimitLookupAt < 30000L || !movedEnough) return
        lastSpeedLimitLookupAt = now
        lastSpeedLimitLocation = location.latitude to location.longitude
        thread {
            try {
                val query = "[out:json];way(around:35," + location.latitude + "," + location.longitude + ")[maxspeed];out tags center 1;"
                val encoded = URLEncoder.encode(query, "UTF-8")
                val connection = URL("https://overpass-api.de/api/interpreter?data=" + encoded).openConnection() as HttpURLConnection
                connection.connectTimeout = 10000
                connection.readTimeout = 12000
                val json = try {
                    connection.setRequestProperty("User-Agent", "Doprava-Android/1.0 (github.com/Santa36low/DOPRAVA)")
                    JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                } finally { connection.disconnect() }
                val elements = json.optJSONArray("elements")
                var limit: Int? = null
                if (elements != null) {
                    for (i in 0 until elements.length()) {
                        val tags = elements.optJSONObject(i)?.optJSONObject("tags") ?: continue
                        val raw = tags.optString("maxspeed")
                        val number = Regex("\\d+").find(raw)?.value?.toIntOrNull()
                        if (number != null) {
                            limit = if (raw.contains("mph", true)) (number * 1.60934).roundToInt() else number
                            break
                        }
                    }
                }
                runOnUiThread {
                    if (limit != null) speedLimitText.text = limit.toString()
                    else speedLimitText.text = "--"
                }
            } catch (_: Exception) {
                runOnUiThread { speedLimitText.text = "--" }
            }
        }
    }

    private fun updateTripSummary() {
        if (!::tripSummaryText.isInitialized || !::tripDetailsText.isInitialized) return
        if (routeDurationMinutes <= 0 || routeDistanceKm <= 0.0) {
            tripSummaryText.text = "—:—"
            tripDetailsText.text = "— h  •  — km"
            return
        }
        val arrival = java.text.SimpleDateFormat("H:mm", Locale("cs", "CZ")).format(java.util.Date(System.currentTimeMillis() + routeDurationMinutes * 60_000L))
        val hours = routeDurationMinutes / 60
        val minutes = routeDurationMinutes % 60
        val duration = if (hours > 0) "${hours}:${minutes.toString().padStart(2, '0')} h" else "${minutes} min"
        tripSummaryText.text = arrival
        tripDetailsText.text = "$duration  •  ${"%.0f".format(Locale("cs", "CZ"), routeDistanceKm)} km"
    }
    private fun updateGuidance(location: Location?) {
        if (location == null || routePoints.isEmpty()) return
        var nearestIndex = 0
        var nearestDistance = Float.MAX_VALUE
        routePoints.forEachIndexed { index, point ->
            val result = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, point.latitude, point.longitude, result)
            if (result[0] < nearestDistance) {
                nearestDistance = result[0]
                nearestIndex = index
            }
        }
        val previousManeuverIndex = currentManeuverIndex
        while (currentManeuverIndex < maneuvers.lastIndex &&
            nearestIndex > maneuvers[currentManeuverIndex].endPointIndex) currentManeuverIndex++
        val next = maneuvers.getOrNull(currentManeuverIndex)
        if (next != null) {
            var metersToTurn = 0f
            val turnEnd = next.endPointIndex.coerceIn(nearestIndex, routePoints.lastIndex)
            for (i in nearestIndex until turnEnd) {
                val a = routePoints[i]
                val b = routePoints[i + 1]
                val segment = FloatArray(1)
                Location.distanceBetween(a.latitude, a.longitude, b.latitude, b.longitude, segment)
                metersToTurn += segment[0]
            }
            guidanceText.text = if (metersToTurn >= 1000f) "%.1f km".format(Locale("cs", "CZ"), metersToTurn / 1000f) else "${metersToTurn.roundToInt()} m"
            val instruction = next.instruction
            val turnIcon = when {
                instruction.contains("vlevo", true) -> "↰"
                instruction.contains("vpravo", true) -> "↱"
                instruction.contains("otoč", true) || instruction.contains("zpět", true) -> "↶"
                instruction.contains("kruhov", true) -> "⟳"
                else -> "↑"
            }
            maneuverIcon.text = turnIcon
            nextGuidanceText.text = instruction
            nextGuidanceText.visibility = if (navigationStarted) View.VISIBLE else View.GONE
        } else {
            guidanceText.text = "Pokračuj"
            maneuverIcon.text = "↑"
            nextGuidanceText.text = "Sleduj trasu k cíli"
            nextGuidanceText.visibility = if (navigationStarted) View.VISIBLE else View.GONE
        }
        val destination = routePoints.last()
        val destinationDistance = FloatArray(1)
        Location.distanceBetween(location.latitude, location.longitude, destination.latitude, destination.longitude, destinationDistance)
        if (destinationDistance[0] < 45f) {
            guidanceText.text = "CÍL"
            nextGuidanceText.text = "Dorazil jsi do cíle"
            locationArrow.visibility = View.GONE
            statusText.text = "Cíl dosažen."
            stopNavigationUpdates()
            navigationStarted = false
            navigationSearchViews.forEach { it.visibility = View.VISIBLE }
            navigationStatus.visibility = View.VISIBLE
            navigationStartButton.visibility = View.VISIBLE
            navigationBottom.setBackgroundColor(Color.rgb(13, 23, 38))
            tripSummaryText.setTextColor(Color.WHITE)
            nextGuidanceText.visibility = View.GONE
            navigateButton.text = "Navigovat znovu"
            navigateButton.isEnabled = true
            navigateButton.setOnClickListener { startNavigationMode() }
        }
    }

    private fun showDestinationSearch() {
        if (searchScreen != null) return
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 24, 20, 20)
            setBackgroundColor(Color.rgb(12, 20, 32))
            elevation = 30f
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "Vyhledat místo"
            textSize = 23f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply {
            text = "Zpět"
            isAllCaps = false
            setOnClickListener { closeDestinationSearch() }
        })
        screen.addView(header)

        val input = EditText(this).apply {
            hint = "Adresa, město nebo firma"
            setSingleLine(true)
            textSize = 18f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(16, 14, 16, 14)
            setBackgroundColor(Color.rgb(37, 52, 73))
        }
        screen.addView(input, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 20 })
        val searchButton = Button(this).apply {
            text = "Hledat"
            isAllCaps = false
            setOnClickListener { runSearch(input.text.toString().trim(), screen) }
        }
        screen.addView(searchButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10 })
        val imageActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        imageActions.addView(Button(this).apply {
            text = "Vyfotit adresu"
            isAllCaps = false
            setOnClickListener {
                pendingOcrInput = input
                try {
                    startActivityForResult(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE), OCR_CAMERA_REQUEST)
                } catch (_: Exception) {
                    Toast.makeText(this@NavigationActivity, "Fotoaparát není dostupný.", Toast.LENGTH_SHORT).show()
                }
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        imageActions.addView(Button(this).apply {
            text = "Vybrat obrázek"
            isAllCaps = false
            setOnClickListener {
                pendingOcrInput = input
                val picker = Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" }
                startActivityForResult(Intent.createChooser(picker, "Vybrat obrázek"), OCR_GALLERY_REQUEST)
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        screen.addView(imageActions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6 })
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(results) }
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = 12 })
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        val navigate = Button(this).apply {
            text = "Navigovat"
            isAllCaps = false
            setOnClickListener {
                val destination = selectedSearchDestination
                if (destination.isBlank()) return@setOnClickListener
                destinationInput.setText(destination)
                startInput.setText("")
                startAfterRoute = true
                closeDestinationSearch()
                calculateRoute()
            }
        }
        val plan = Button(this).apply {
            text = "Naplánovat trasu"
            isAllCaps = false
            setOnClickListener {
                val destination = selectedSearchDestination
                if (destination.isBlank()) return@setOnClickListener
                destinationInput.setText(destination)
                startInput.setText("")
                startAfterRoute = false
                closeDestinationSearch()
                calculateRoute()
            }
        }
        actionRow.addView(navigate, LinearLayout.LayoutParams(0, -2, 1f))
        actionRow.addView(plan, LinearLayout.LayoutParams(0, -2, 1f))
        screen.addView(actionRow)
        screen.tag = actionRow
        rootLayout.addView(screen, FrameLayout.LayoutParams(-1, -1))
        searchScreen = screen
        results.tag = "search_results"
        actionRow.tag = "search_actions"
    }

    @Deprecated("Uses the legacy activity result API for camera and gallery intents")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val target = pendingOcrInput ?: return
        when (requestCode) {
            OCR_GALLERY_REQUEST -> {
                val uri = data?.data ?: return
                try {
                    recognizeAddressImage(InputImage.fromFilePath(this, uri), target)
                } catch (e: Exception) {
                    Toast.makeText(this, "Obrázek se nepodařilo načíst.", Toast.LENGTH_LONG).show()
                }
            }
            OCR_CAMERA_REQUEST -> {
                val bitmap = data?.extras?.get("data") as? Bitmap
                if (bitmap == null) {
                    Toast.makeText(this, "Fotoaparát nevrátil obrázek.", Toast.LENGTH_SHORT).show()
                    return
                }
                recognizeAddressImage(InputImage.fromBitmap(bitmap, 0), target)
            }
        }
    }

    private fun recognizeAddressImage(image: InputImage, target: EditText) {
        Toast.makeText(this, "Rozpoznávám text z obrázku…", Toast.LENGTH_SHORT).show()
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                recognizer.close()
                val lines = result.textBlocks.flatMap { block -> block.lines }.map { it.text.trim() }.filter { it.isNotBlank() }
                if (lines.isEmpty()) {
                    Toast.makeText(this, "Na obrázku se nepodařilo rozpoznat žádný text.", Toast.LENGTH_LONG).show()
                    return@addOnSuccessListener
                }
                val addressLine = lines.firstOrNull { it.contains(Regex("\\d")) } ?: lines.first()
                target.setText(addressLine)
                target.setSelection(target.text.length)
                target.requestFocus()
                Toast.makeText(this, "Text rozpoznán. Zkontroluj adresu a klepni na Hledat.", Toast.LENGTH_LONG).show()
            }
            .addOnFailureListener {
                recognizer.close()
                Toast.makeText(this, "Rozpoznání obrázku se nezdařilo.", Toast.LENGTH_LONG).show()
            }
    }

    private fun closeDestinationSearch() {
        searchScreen?.let { rootLayout.removeView(it) }
        searchScreen = null
    }

    private fun runSearch(query: String, screen: View) {
        if (query.isBlank()) {
            Toast.makeText(this, "Zadej hledané místo.", Toast.LENGTH_SHORT).show()
            return
        }
        val results = screen.findViewWithTag<LinearLayout>("search_results") ?: return
        val actions = screen.findViewWithTag<LinearLayout>("search_actions") ?: return
        results.removeAllViews()
        selectedSearchDestination = ""
        actions.visibility = View.GONE
        val loading = TextView(this).apply {
            text = "Vyhledávám…"
            textSize = 16f
            setTextColor(Color.WHITE)
        }
        results.addView(loading)
        thread {
            try {
                val encoded = URLEncoder.encode(query, "UTF-8")
                val connection = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=8&q=" + encoded).openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                connection.setRequestProperty("User-Agent", "Doprava-Android/1.0 (github.com/Santa36low/DOPRAVA)")
                val found = try { JSONArray(connection.inputStream.bufferedReader().use { it.readText() }) }
                    finally { connection.disconnect() }
                runOnUiThread {
                    results.removeAllViews()
                    if (found.length() == 0) {
                        results.addView(TextView(this).apply {
                            text = "Místo nebylo nalezeno."
                            setTextColor(Color.WHITE)
                            textSize = 16f
                        })
                        return@runOnUiThread
                    }
                    for (i in 0 until found.length()) {
                        val item = found.getJSONObject(i)
                        val label = item.optString("display_name", query)
                        val destination = "@${item.getString("lat")},${item.getString("lon")}"
                        results.addView(Button(this).apply {
                            text = label
                            isAllCaps = false
                            textSize = 14f
                            setOnClickListener {
                                selectedSearchDestination = destination
                                actions.visibility = View.VISIBLE
                                for (j in 0 until results.childCount) {
                                    val child = results.getChildAt(j)
                                    if (child is Button) child.isSelected = child === this
                                }
                            }
                        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 6 })
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    results.removeAllViews()
                    results.addView(TextView(this).apply {
                        text = "Vyhledávání selhalo: ${e.message ?: "chyba"}"
                        setTextColor(Color.WHITE)
                    })
                }
            }
        }
    }

    private fun geocode(query: String): Pair<Double, Double> {
        val coordinateMatch = Regex("^@?\\s*(-?\\d+(?:\\.\\d+)?)\\s*,\\s*(-?\\d+(?:\\.\\d+)?)\\s*$").matchEntire(query)
        if (coordinateMatch != null) {
            val lat = coordinateMatch.groupValues[1].toDouble()
            val lon = coordinateMatch.groupValues[2].toDouble()
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) throw IllegalArgumentException("Souřadnice jsou mimo rozsah.")
            return lat to lon
        }
        val encoded = URLEncoder.encode(query, "UTF-8")
        val connection = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q=$encoded").openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        connection.setRequestProperty("User-Agent", "Doprava-Android/1.0 (cz.santa36low.doprava)")
        try {
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val result = JSONArray(body)
            if (result.length() == 0) throw IllegalStateException("Místo nebylo nalezeno: $query")
            val item = result.getJSONObject(0)
            return item.getString("lat").toDouble() to item.getString("lon").toDouble()
        } finally { connection.disconnect() }
    }

    private fun requestTruckRoute(locations: List<Pair<Double, Double>>): Triple<List<LatLng>, String, List<NavManeuver>> {
        val useTruckProfile = vehicleHeight > 0 && vehicleWidth > 0 && vehicleWeight > 0
        if (locations.size > 25) throw IllegalArgumentException("Valhalla podporuje nejvýše 25 bodů v jedné trase.")

        // Veřejný FOSSGIS server: trasu počítáme jen na výslovný požadavek
        // nebo při odklonu, nikdy při každém GPS bodu.
        synchronized(ROUTING_REQUEST_LOCK) {
            val waitMs = 1100L - (System.currentTimeMillis() - lastRoutingRequestAt)
            if (waitMs > 0) Thread.sleep(waitMs)
            lastRoutingRequestAt = System.currentTimeMillis()
        }

        val points = JSONArray()
        locations.forEach { (lat, lon) ->
            points.put(JSONObject().put("lat", lat).put("lon", lon))
        }

        val costing = if (useTruckProfile) "truck" else "auto"
        val payload = JSONObject()
            .put("locations", points)
            .put("costing", costing)
            .put("units", "km")
            .put("language", "cs-CZ")
            .put("shape_format", "polyline6")
            .put("directions_type", "instructions")

        if (useTruckProfile) {
            val truckOptions = JSONObject()
                .put("height", vehicleHeight)
                .put("width", vehicleWidth)
                .put("weight", vehicleWeight)
                .put("use_highways", 0.9)
                .put("use_truck_route", 0.7)
                .put("low_class_penalty", 90.0)
                .put("low_class_factor", 2.5)
            payload.put("costing_options", JSONObject().put("truck", truckOptions))
        }

        val connection = URL(VALHALLA_ROUTE_URL).openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 20000
        connection.readTimeout = 35000
        connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("X-Client-Id", VALHALLA_CLIENT_ID)
        connection.setRequestProperty("User-Agent", "Doprava-Android/1.0 (github.com/Santa36low/DOPRAVA)")
        try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream.bufferedReader().use { it.readText() }
            if (code !in 200..299) {
                val detail = try { JSONObject(body).optString("error").ifBlank { body.take(220) } } catch (_: Exception) { body.take(220) }
                throw IllegalStateException("Valhalla vrátila chybu $code: $detail")
            }

            val json = JSONObject(body)
            val trip = json.optJSONObject("trip") ?: throw IllegalStateException(
                json.optJSONObject("error")?.optString("message") ?: "Valhalla nevrátila výsledek trasy."
            )
            val legs = trip.optJSONArray("legs") ?: JSONArray()
            val routePoints = ArrayList<LatLng>()
            val parsedManeuvers = ArrayList<NavManeuver>()
            var shapeOffset = 0

            for (legIndex in 0 until legs.length()) {
                val leg = legs.getJSONObject(legIndex)
                val encodedShape = leg.optString("shape")
                if (encodedShape.isNotBlank()) {
                    val legPoints = decodePolyline6(encodedShape)
                    if (routePoints.isNotEmpty() && legPoints.isNotEmpty()) {
                        shapeOffset = routePoints.size - 1
                        routePoints.addAll(legPoints.drop(1))
                    } else {
                        shapeOffset = routePoints.size
                        routePoints.addAll(legPoints)
                    }
                }
                val maneuvers = leg.optJSONArray("maneuvers") ?: JSONArray()
                for (maneuverIndex in 0 until maneuvers.length()) {
                    val maneuver = maneuvers.getJSONObject(maneuverIndex)
                    val instruction = maneuver.optString("instruction").ifBlank { "Pokračuj podle trasy" }
                    val endShapeIndex = maneuver.optInt("end_shape_index", 0)
                    parsedManeuvers.add(NavManeuver(instruction, shapeOffset + endShapeIndex))
                }
            }

            if (routePoints.size < 2) throw IllegalStateException("Valhalla nevrátila použitelnou geometrii trasy.")
            val summary = trip.optJSONObject("summary") ?: JSONObject()
            val km = summary.optDouble("length", 0.0)
            val minutes = (summary.optDouble("time", 0.0) / 60.0).roundToInt()
            val profileLabel = if (useTruckProfile) "kamionový profil" else "běžný profil bez vozidla"
            return Triple(
                routePoints,
                "Valhalla • ${"%.1f".format(Locale("cs", "CZ"), km)} km • přibližně $minutes min • $profileLabel • omezení dle dostupných mapových dat",
                parsedManeuvers
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun decodePolyline6(encoded: String): List<LatLng> {
        val result = ArrayList<LatLng>()
        var index = 0
        var lat = 0
        var lon = 0
        while (index < encoded.length) {
            var shift = 0
            var value = 0
            var b: Int
            do {
                b = encoded[index++].code - 63
                value = value or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            lat += if ((value and 1) != 0) (value shr 1).inv() else value shr 1
            shift = 0
            value = 0
            do {
                b = encoded[index++].code - 63
                value = value or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            lon += if ((value and 1) != 0) (value shr 1).inv() else value shr 1
            result.add(LatLng(lat / 1e6, lon / 1e6))
        }
        return result
    }

    private fun drawRoute() {
        if (!mapReady || routePoints.isEmpty()) return
        mapView.getMapAsync { map ->
            routePolyline?.let { map.removePolyline(it) }
            val visiblePoints = if (navigationStarted && currentLocation != null) {
                remainingRoutePoints(currentLocation!!)
            } else routePoints
            if (visiblePoints.size >= 2) {
                routePolyline = map.addPolyline(
                    PolylineOptions().addAll(visiblePoints)
                        .color(Color.rgb(25, 105, 235)).width(8f)
                )
            }
            if (!navigationStarted) {
                map.addMarker(MarkerOptions().position(routePoints.first()).title("Start"))
                map.addMarker(MarkerOptions().position(routePoints.last()).title("Cíl"))
                val bounds = LatLngBounds.Builder()
                routePoints.forEach { bounds.include(it) }
                map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), 70))
            }
        }
    }

    private fun remainingRoutePoints(location: Location): List<LatLng> {
        if (routePoints.size < 2) return routePoints
        val nearestIndex = nearestRoutePointIndex(location)
        val remaining = mutableListOf(LatLng(location.latitude, location.longitude))
        val nextIndex = (nearestIndex + 1).coerceAtMost(routePoints.lastIndex)
        for (index in nextIndex..routePoints.lastIndex) {
            val point = routePoints[index]
            val last = remaining.last()
            if (last.latitude != point.latitude || last.longitude != point.longitude) remaining.add(point)
        }
        return remaining
    }

    private fun updateNavigationRouteLine(location: Location) {
        if (!mapReady || !navigationStarted || routePoints.size < 2) return
        val visiblePoints = remainingRoutePoints(location)
        if (visiblePoints.size < 2) return
        mapView.getMapAsync { map ->
            routePolyline?.let { map.removePolyline(it) }
            routePolyline = map.addPolyline(
                PolylineOptions().addAll(visiblePoints)
                    .color(Color.rgb(25, 105, 235)).width(8f)
            )
        }
    }

    private fun navigationStatePreferences() = getSharedPreferences("active_navigation", MODE_PRIVATE)

    private fun persistSavedNavigation() {
        if (!navigationStarted || routePoints.size < 2) return
        val points = JSONArray()
        routePoints.forEach { point ->
            points.put(JSONArray().put(point.latitude).put(point.longitude))
        }
        val steps = JSONArray()
        maneuvers.forEach { maneuver ->
            steps.put(JSONObject()
                .put("instruction", maneuver.instruction)
                .put("endPointIndex", maneuver.endPointIndex))
        }
        navigationStatePreferences().edit()
            .putBoolean("active", true)
            .putString("route_points", points.toString())
            .putString("maneuvers", steps.toString())
            .putString("route_summary", routeSummary)
            .putString("destination", destinationInput.text.toString())
            .putFloat("route_distance_km", routeDistanceKm.toFloat())
            .putInt("route_duration_minutes", routeDurationMinutes)
            .putInt("maneuver_index", currentManeuverIndex)
            .putBoolean("navigation_3d", navigation3D)
            .apply()
    }

    private fun restoreSavedNavigation() {
        val prefs = navigationStatePreferences()
        if (!prefs.getBoolean("active", false)) return
        try {
            val pointsJson = JSONArray(prefs.getString("route_points", "[]"))
            val restoredPoints = ArrayList<LatLng>()
            for (i in 0 until pointsJson.length()) {
                val pair = pointsJson.getJSONArray(i)
                restoredPoints.add(LatLng(pair.getDouble(0), pair.getDouble(1)))
            }
            if (restoredPoints.size < 2) {
                clearSavedNavigation()
                return
            }
            val stepsJson = JSONArray(prefs.getString("maneuvers", "[]"))
            val restoredManeuvers = ArrayList<NavManeuver>()
            for (i in 0 until stepsJson.length()) {
                val step = stepsJson.getJSONObject(i)
                restoredManeuvers.add(NavManeuver(
                    step.optString("instruction"),
                    step.optInt("endPointIndex")
                ))
            }
            routePoints = restoredPoints
            maneuvers = restoredManeuvers
            routeSummary = prefs.getString("route_summary", "Obnovená naplánovaná trasa").orEmpty()
            routeDistanceKm = prefs.getFloat("route_distance_km", 0f).toDouble()
            routeDurationMinutes = prefs.getInt("route_duration_minutes", 0)
            currentManeuverIndex = prefs.getInt("maneuver_index", 0)
            navigation3D = prefs.getBoolean("navigation_3d", false)
            navigationStarted = true
            destinationInput.setText(prefs.getString("destination", ""))
            updateTripSummary()
            statusText.text = "Obnovuji aktivní navigaci…"
        } catch (_: Exception) {
            clearSavedNavigation()
            navigationStarted = false
            routePoints = emptyList()
            maneuvers = emptyList()
        }
    }

    private fun clearSavedNavigation() {
        navigationStatePreferences().edit().clear().apply()
    }

    override fun onBackPressed() {
        persistSavedNavigation()
        super.onBackPressed()
    }

    override fun onStart() { super.onStart(); if (::mapView.isInitialized) mapView.onStart() }
    override fun onResume() { super.onResume(); if (::mapView.isInitialized) mapView.onResume() }
    override fun onPause() { if (::mapView.isInitialized) mapView.onPause(); super.onPause() }
    override fun onStop() { if (::mapView.isInitialized) mapView.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); if (::mapView.isInitialized) mapView.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { if (::mapView.isInitialized) mapView.onSaveInstanceState(outState); super.onSaveInstanceState(outState) }
    override fun onDestroy() { persistSavedNavigation(); stopNavigationUpdates(); if (::mapView.isInitialized) mapView.onDestroy(); super.onDestroy() }
}
