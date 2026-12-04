package cz.santa36low.doprava

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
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
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.annotations.MarkerOptions
import org.maplibre.android.annotations.PolylineOptions
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import android.speech.tts.TextToSpeech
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
    private lateinit var startInput: EditText
    private lateinit var destinationInput: EditText
    private lateinit var stopsContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var previewButton: Button
    private lateinit var navigateButton: Button
    private lateinit var progress: ProgressBar
    private lateinit var guidanceText: TextView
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
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false
    private var navigation3D = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        textToSpeech = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) textToSpeech?.language = Locale("cs", "CZ")
        }
        buildLayout()
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync { map ->
            // Vector map podklad je ostrejsi pri priblizovani a nezavisi na Mapbox raster tiles.
            map.setStyle("https://tiles.openfreemap.org/styles/liberty") {
                mapReady = true
                map.uiSettings.isLogoEnabled = true
                map.uiSettings.isCompassEnabled = true
                drawRoute()
                currentLocation?.let {
                    map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.latitude, it.longitude), 13.0))
                }
            }
        }
        loadSelectedVehicle()
        locateUser()
    }

    private fun buildLayout() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(241, 245, 249))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 12, 16, 10)
            setBackgroundColor(Color.WHITE)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "Kamionová navigace"
            textSize = 21f
            setTextColor(Color.rgb(20, 54, 86))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply {
            text = "Zavřít"
            setOnClickListener { finish() }
        })
        panel.addView(header)
        startInput = field("Odkud – prázdné = moje poloha")
        panel.addView(startInput)
        destinationInput = field("Kam chceš jet?")
        panel.addView(destinationInput)
        val placeActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        placeActions.addView(Button(this).apply {
            text = "☆ Uložit cíl"
            setOnClickListener { saveFavoriteDestination() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        placeActions.addView(Button(this).apply {
            text = "Oblíbené / nedávné"
            setOnClickListener { showSavedPlaces() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        panel.addView(placeActions)
        panel.addView(Button(this).apply {
            text = "Najít místa podél trasy"
            setOnClickListener { searchPlacesAlongRoute() }
        })
        stopsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(stopsContainer)
        panel.addView(Button(this).apply {
            text = "+ Přidat zastávku"
            setOnClickListener { addStopField() }
        })
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        previewButton = Button(this).apply {
            text = "Zobrazit trasu"
            setOnClickListener { calculateRoute() }
        }
        actions.addView(previewButton, LinearLayout.LayoutParams(0, -2, 1f))
        progress = ProgressBar(this).apply { visibility = View.GONE }
        actions.addView(progress, LinearLayout.LayoutParams(44, 44))
        panel.addView(actions)
        navigateButton = Button(this).apply {
            text = "Navigovat"
            isEnabled = false
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(22, 145, 85))
            setOnClickListener { startNavigationMode() }
        }
        panel.addView(navigateButton, LinearLayout.LayoutParams(-1, -2))
        statusText = TextView(this).apply {
            text = "Zjišťuji polohu a načítám parametry vybraného vozidla…"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(3, 5, 3, 2)
        }
        panel.addView(statusText)
        guidanceText = TextView(this).apply {
            text = "Po výpočtu trasy se zde zobrazí pokyny k jízdě."
            textSize = 17f
            setTextColor(Color.rgb(20, 54, 86))
            setPadding(8, 10, 8, 10)
            setBackgroundColor(Color.rgb(232, 240, 248))
        }
        panel.addView(guidanceText)
        val scroll = ScrollView(this).apply { isFillViewport = false; addView(panel) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        val mapContainer = FrameLayout(this)
        mapView = MapView(this)
        mapContainer.addView(mapView, FrameLayout.LayoutParams(-1, -1))
        val cameraControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(8, 8, 8, 8)
        }
        val twoDButton = Button(this).apply {
            text = "2D"
            setOnClickListener { setNavigationCamera(false) }
        }
        val threeDButton = Button(this).apply {
            text = "3D"
            setOnClickListener { setNavigationCamera(true) }
        }
        cameraControls.addView(twoDButton)
        cameraControls.addView(threeDButton)
        val controlsParams = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END)
        mapContainer.addView(cameraControls, controlsParams)
        root.addView(mapContainer, LinearLayout.LayoutParams(-1, 0, 1f))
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
                    if (mapReady) mapView.getMapAsync { it.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.latitude, location.longitude), 13.0)) }
                    if (startInput.text.isNullOrBlank()) startInput.hint = "Odkud – moje poloha"
                    if (statusText.text.toString().startsWith("Zjišťuji")) statusText.text = "Poloha připravena. Zadej cíl a zobraz náhled trasy."
                } else {
                    client.lastLocation.addOnSuccessListener { last ->
                        currentLocation = last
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
        val useTruckProfile = vehicleHeight > 0 && vehicleWidth > 0 && vehicleWeight > 0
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
                    currentManeuverIndex = 0
                    if (!forceCurrentStart) navigationStarted = false
                    isRecalculating = false
                    statusText.text = if (forceCurrentStart && navigationStarted) "Trasa byla automaticky přepočítána." else routeSummary + " • Zkontroluj trasu a stiskni Navigovat."
                    previewButton.isEnabled = true
                    navigateButton.isEnabled = true
                    navigateButton.text = if (navigationStarted) "Ukončit navigaci" else "Navigovat"
                    progress.visibility = View.GONE
                    if (mapReady) drawRoute()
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
        setNavigationCamera(true)
        navigateButton.text = "Ukončit navigaci"
        navigateButton.isEnabled = true
        navigateButton.setOnClickListener {
            stopNavigationUpdates()
            navigationStarted = false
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
                if (!navigationStarted || routePoints.isEmpty()) return
                updateGuidance(location)
                val distanceToRoute = distanceToRouteMeters(location)
                val now = System.currentTimeMillis()
                if (distanceToRoute > 100f && !isRecalculating && now - lastRerouteAt > 15000L) {
                    lastRerouteAt = now
                    isRecalculating = true
                    statusText.text = "Jsi mimo trasu (${distanceToRoute.roundToInt()} m). Přepočítávám…"
                    calculateRoute(forceCurrentStart = true)
                }
                if (mapReady) mapView.getMapAsync { map ->
                    val bearing = if (location.hasBearing()) location.bearing.toDouble() else map.cameraPosition.bearing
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
            val bearing = if (navigationStarted && location?.hasBearing() == true) {
                location.bearing.toDouble()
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

    private fun distanceToRouteMeters(location: Location): Float {
        var best = Float.MAX_VALUE
        routePoints.forEach { point ->
            val result = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, point.latitude, point.longitude, result)
            if (result[0] < best) best = result[0]
        }
        return best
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
        if (navigationStarted && currentManeuverIndex != previousManeuverIndex) {
            val spoken = maneuvers.getOrNull(currentManeuverIndex)?.instruction
            if (!spoken.isNullOrBlank() && ttsReady) textToSpeech?.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "nav-step-$currentManeuverIndex")
        }
        val next = maneuvers.getOrNull(currentManeuverIndex)
        guidanceText.text = if (next != null) {
            "DALŠÍ POKYN\n${next.instruction}\n\nVzdálenost od trasy: ${nearestDistance.roundToInt()} m"
        } else {
            "Pokračuj po trase k cíli.\nVzdálenost od trasy: ${nearestDistance.roundToInt()} m"
        }
        val destination = routePoints.last()
        val destinationDistance = FloatArray(1)
        Location.distanceBetween(location.latitude, location.longitude, destination.latitude, destination.longitude, destinationDistance)
        if (destinationDistance[0] < 45f) {
            guidanceText.text = "DORAZIL JSI DO CÍLE"
            statusText.text = "Cíl dosažen."
            stopNavigationUpdates()
            navigationStarted = false
            navigateButton.text = "Navigovat znovu"
            navigateButton.isEnabled = true
            navigateButton.setOnClickListener { startNavigationMode() }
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
            .put("units", "kilometers")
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
            map.clear()
            map.addPolyline(PolylineOptions().addAll(routePoints).color(Color.rgb(20, 105, 180)).width(7f))
            map.addMarker(MarkerOptions().position(routePoints.first()).title("Start"))
            map.addMarker(MarkerOptions().position(routePoints.last()).title("Cíl"))
            val bounds = LatLngBounds.Builder()
            routePoints.forEach { bounds.include(it) }
            map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds.build(), 70))
        }
    }

    override fun onStart() { super.onStart(); if (::mapView.isInitialized) mapView.onStart() }
    override fun onResume() { super.onResume(); if (::mapView.isInitialized) mapView.onResume() }
    override fun onPause() { if (::mapView.isInitialized) mapView.onPause(); super.onPause() }
    override fun onStop() { if (::mapView.isInitialized) mapView.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); if (::mapView.isInitialized) mapView.onLowMemory() }
    override fun onSaveInstanceState(outState: Bundle) { if (::mapView.isInitialized) mapView.onSaveInstanceState(outState); super.onSaveInstanceState(outState) }
    override fun onDestroy() { stopNavigationUpdates(); textToSpeech?.stop(); textToSpeech?.shutdown(); if (::mapView.isInitialized) mapView.onDestroy(); super.onDestroy() }
}
