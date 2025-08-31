package com.anofax.handsfree

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.location.Location
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.ai.client.generativeai.Chat
import com.google.ai.client.generativeai.GenerativeModel
import com.google.ai.client.generativeai.type.FunctionCallPart
import com.google.ai.client.generativeai.type.FunctionResponsePart
import com.google.ai.client.generativeai.type.Schema
import com.google.ai.client.generativeai.type.Tool
import com.google.ai.client.generativeai.type.content
import com.google.ai.client.generativeai.type.defineFunction
import com.google.android.gms.maps.model.LatLng
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.CircularBounds
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.net.PlacesClient
import com.google.android.libraries.places.api.net.SearchByTextRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.system.exitProcess

class ConversationService : Service() {

    private val tag = "ConversationService"
    private val channelId = "ConversationServiceChannel"
    private val notificationId = 1
    private val ttsUtteranceId = "HANDSFREE_UTTERANCE"

    // Core Components
    private lateinit var textToSpeech: TextToSpeech
    private lateinit var generativeModel: GenerativeModel
    private lateinit var locationProvider: LocationProvider
    private var speechRecognizer: SpeechRecognizer? = null
    private lateinit var chat: Chat
    private lateinit var placesClient: PlacesClient

    // State Management
    private val _conversationLog = MutableStateFlow("")
    val conversationLog = _conversationLog.asStateFlow()

    private var notification: Notification? = null

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.IO)
    private lateinit var mainHandler: Handler

    inner class LocalBinder : Binder() {
        fun getService(): ConversationService = this@ConversationService
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        mainHandler = Handler(Looper.getMainLooper())
        createNotificationChannel()
        locationProvider = LocationProvider(this)
        Places.initialize(applicationContext, BuildConfig.GOOGLE_MAPS_API_KEY)
        placesClient = Places.createClient(this)
        initializeTextToSpeech()
        initializeGemini()
        initializeSpeechRecognizer()
        chat = generativeModel.startChat()
        _conversationLog.value = "Starting conversation..."
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (notification == null) {
            notification = createNotification()
            startForeground(notificationId, notification)
            startListening()
        }
        return START_STICKY
    }

    private fun initializeTextToSpeech() {
        textToSpeech = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech.language = Locale.getDefault()
                textToSpeech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == ttsUtteranceId) {
                            mainHandler.post { startListening() }
                        }
                    }
                    override fun onError(utteranceId: String?) {}
                })
            } else {
                Log.e(tag, "FATAL: TextToSpeech initialization failed with status: $status")
                stopSelf()
            }
        }
    }

    private suspend fun searchGoogleMaps(query: String, location: Location): String = suspendCoroutine { continuation ->
        val placeFields = listOf(Place.Field.NAME, Place.Field.FORMATTED_ADDRESS, Place.Field.LAT_LNG)
        val latLng = LatLng(location.latitude, location.longitude)
        val request = SearchByTextRequest.builder(query, placeFields)
            .setLocationBias(CircularBounds.newInstance(latLng, 10000.0))
            .setMaxResultCount(5)
            .build()
        placesClient.searchByText(request).addOnSuccessListener { response ->
            val places = response.places.joinToString("\n") {
                val placeLocation = Location("").apply {
                    latitude = it.location!!.latitude
                    longitude = it.location!!.longitude
                }
                val distance = location.distanceTo(placeLocation)
                "  - ${it.displayName} ${it.formattedAddress}, lat=${it.location?.latitude}, long=${it.location?.longitude}, distance=${distance.toInt()}m "
            }
            Log.e(tag, "Found these places:\n$places")
            continuation.resume("Found these places:\n$places")
        }.addOnFailureListener { exception ->
            throw exception
        }
    }


    private fun initializeGemini() {
            val geminiTool = Tool(
                functionDeclarations = listOf(
                    defineFunction(
                        name = "searchGoogleMaps",
                        description = "Use this tool to find information about places, such as restaurants, stores, or landmarks.",
                        parameters = listOf(
                            Schema.str("query", "The user's search query, such as 'coffee shops near me' or 'closest gas station'.")
                        )
                    ),
                    defineFunction(
                        name = "getRoute",
                        description = "Retrieve the route using OpenRouteService",
                        parameters = listOf(
                            Schema.double("latitude", ""),
                            Schema.double("longitude", "")
                        )
                    ),
                    defineFunction(
                        name = "exit",
                        description = "Shuts down the service and the entire app.",
                    )
                )
            )
            generativeModel = GenerativeModel(
                modelName = "gemini-2.5-flash",
                apiKey = BuildConfig.GEMINI_API_KEY,
                systemInstruction = content { text("""
        You are a navigation chatbot that 1. helps users to find places, 
        and 2. provides navigation instructions. The user explains where they want to go.
        You must use the searchGoogleMaps tool to identify the target location, ask for clarification and confirmation as necessary. Be concise, include only the most relevant information, 
        not complete addresses. The response is spoken using TTS, don't include formatting or metadata.
        When the user confirms a location, you should use the getRoute tool to get the route, then you give a quick overview over the trip,
        like distance, time, maybe slope, and provide instructions for the first segment.""") },
                tools = listOf(geminiTool)
            )
    }

    private fun initializeSpeechRecognizer() {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(recognitionListener)
        }
    }

    private fun startListening() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        }
        speechRecognizer?.startListening(intent)
        appendToLog("Listening...")
    }

    private fun sendToGemini(userText: String) {
        appendToLog("**You:** $userText")
        serviceScope.launch {
            val location = locationProvider.getCurrentLocation()
            val promptWithContext = "My current location is latitude: ${location.latitude}, longitude: ${location.longitude}. User said: $userText"
            var response = chat.sendMessage(promptWithContext)

            while (true) {
                val functionCalls = response.functionCalls
                if (functionCalls.isEmpty()) {
                    val responseToSpeak = response.text ?: "Sorry, I didn't understand. Can you repeat?"
                    appendToLog("*Gemini:* $responseToSpeak")
                    speakText(responseToSpeak)
                    break
                }

                val functionResponses = functionCalls.map { call ->
                    callFunction(call, location)
                }
                response = chat.sendMessage(content("function") {
                    parts.addAll(functionResponses)
                })
            }
        }
    }

    private fun getRoute(latitude: Double, longitude: Double, myLocation: Location): String {
        val url = URL("https://api.openrouteservice.org/v2/directions/cycling-regular/geojson")
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.setRequestProperty("Authorization", BuildConfig.OPENROUTESERVICE_API_KEY)
        connection.setRequestProperty("Content-Type", "application/json")
        connection.doOutput = true

        val body = JSONObject()
        val coordinates = JSONArray()
        val myCoordinates = JSONArray(arrayOf(myLocation.longitude, myLocation.latitude))
        val destinationCoordinates = JSONArray(arrayOf(longitude, latitude))
        coordinates.put(myCoordinates)
        coordinates.put(destinationCoordinates)
        body.put("coordinates", coordinates)
        body.put("instructions", "true")
        body.put("elevation", "true")
        val extraInfo = JSONArray(arrayOf("surface", "steepness"))
        body.put("extra_info", extraInfo)

        connection.outputStream.use { os ->
            val input = body.toString().toByteArray(charset("utf-8"))
            os.write(input, 0, input.size)
        }

        return try {
            val reader = BufferedReader(InputStreamReader(connection.inputStream))
            val response = reader.readText()
            Log.e(tag, "Response: $response")
            reader.close()
            response
        } finally {
            connection.disconnect()
        }
    }


    private suspend fun callFunction(functionCall: FunctionCallPart, location: Location): FunctionResponsePart {
        val functionName = functionCall.name
        val functionArgs = functionCall.args
        if (functionName == "searchGoogleMaps") {
            val query = functionArgs["query"] as String
            val searchResult = searchGoogleMaps(query, location)
            return FunctionResponsePart(functionName, JSONObject().put("result", searchResult))
        }
        if (functionName == "getRoute") {
            val latitude = functionArgs["latitude"].toString().toDouble()
            val longitude = functionArgs["longitude"].toString().toDouble()
            val route = getRoute(latitude, longitude, location)
            return FunctionResponsePart(functionName, JSONObject().put("result", route))
        }
        if (functionName == "exit") {
            stopSelf()
            exitProcess(0)
            return FunctionResponsePart(functionName, JSONObject().put("result", "ok"))
        }
        return FunctionResponsePart(functionName, JSONObject().put("error", "Unknown function: $functionName"))
    }

    private fun speakText(text: String) {
        textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, ttsUtteranceId)
    }

    private fun appendToLog(text: String) {
        _conversationLog.value += text + "\n\n"
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onResults(results: Bundle?) {
            val recognizedText = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (recognizedText != null) {
                sendToGemini(recognizedText)
            } else {
                // If no text is recognized, just start listening again.
                startListening()
            }
        }

        override fun onError(error: Int) {
            // For non-fatal errors, just restart the listener.
            if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED || error == SpeechRecognizer.ERROR_CLIENT) {
                startListening()
            } else {
                Log.e(tag, "Speech Recognizer Error: $error. Stopping service.")
                stopSelf()
            }
        }

        override fun onReadyForSpeech(p0: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(p0: Float) {}
        override fun onBufferReceived(p0: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(p0: Bundle?) {}
        override fun onEvent(p0: Int, p1: Bundle?) {}
    }

    private fun createNotificationChannel() {
        val serviceChannel = NotificationChannel(
            channelId,
            "Conversation Service Channel",
            NotificationManager.IMPORTANCE_DEFAULT
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(serviceChannel)
    }

    private fun createNotification(): Notification {
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Handsfree Navigator")
            .setContentText("Handsfree navigator is active.")
            .setSmallIcon(R.mipmap.ic_launcher) // Replace with a real icon
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        textToSpeech.stop()
        textToSpeech.shutdown()
        speechRecognizer?.stopListening()
        speechRecognizer?.destroy()
        locationProvider.stop()
        appendToLog("Conversation stopped.")
    }
}