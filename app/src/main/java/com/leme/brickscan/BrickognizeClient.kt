package com.leme.brickscan

import org.json.JSONObject
import java.io.DataOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class BrickMatch(
    val id: String,
    val name: String,
    val type: String,
    val category: String,
    val score: Double,
    val externalUrl: String
)

object BrickognizeClient {
    private const val ENDPOINT = "https://api.brickognize.com/predict/"

    fun predict(imageBytes: ByteArray): List<BrickMatch> {
        val boundary = "----BrickScan${UUID.randomUUID().toString().replace("-", "")}"
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.setRequestProperty("User-Agent", "BrickScanAndroid/1.0")
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")

        DataOutputStream(conn.outputStream).use { out ->
            out.writeBytes("--$boundary\r\n")
            out.writeBytes("Content-Disposition: form-data; name=\"query_image\"; filename=\"brick.jpg\"\r\n")
            out.writeBytes("Content-Type: image/jpeg\r\n\r\n")
            out.write(imageBytes)
            out.writeBytes("\r\n--$boundary--\r\n")
            out.flush()
        }

        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.readText() ?: ""
        if (code !in 200..299) {
            throw IllegalStateException("Brickognize HTTP $code: ${body.take(180)}")
        }

        val json = JSONObject(body)
        val items = json.optJSONArray("items") ?: return emptyList()
        val matches = mutableListOf<BrickMatch>()
        for (i in 0 until items.length().coerceAtMost(6)) {
            val obj = items.getJSONObject(i)
            val id = obj.optString("id", "")
            if (id.isEmpty()) continue
            var url = ""
            val extSites = obj.optJSONArray("external_sites")
            if (extSites != null && extSites.length() > 0) {
                url = extSites.getJSONObject(0).optString("url", "")
            }
            matches.add(
                BrickMatch(
                    id = id,
                    name = obj.optString("name", id),
                    type = obj.optString("type", "part"),
                    category = obj.optString("category", ""),
                    score = obj.optDouble("score", 0.0),
                    externalUrl = url
                )
            )
        }
        return matches
    }
}
