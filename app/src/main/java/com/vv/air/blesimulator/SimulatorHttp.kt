package com.vv.air.blesimulator

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private fun normalizedBase(raw: String): String? {
  val t = raw.trim()
  if (t.isEmpty()) return null
  return if (t.endsWith("/")) t.dropLast(1) else t
}

private fun httpGetJson(url: String): Pair<Int, String> {
  val conn = (URL(url).openConnection() as HttpURLConnection).apply {
    requestMethod = "GET"
    connectTimeout = 30_000
    readTimeout = 30_000
    setRequestProperty("Accept", "application/json")
  }
  try {
    val code = conn.responseCode
    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
    val body = stream?.use { it.readBytes().toString(StandardCharsets.UTF_8) } ?: ""
    return code to body
  } finally {
    conn.disconnect()
  }
}

object FirmwareAvailableFetch {
  data class Response(val latestVersion: String, val downloadUrl: String?, val sha256: String?)

  class FetchException(message: String) : Exception(message)

  fun fetch(baseURL: String): Response {
    val base = normalizedBase(baseURL) ?: throw FetchException("Set API base URL (e.g. http://127.0.0.1:8080 or your deployed origin).")
    val url = "$base/airfryer/firmware/available"
    val (code, body) = httpGetJson(url)
    if (code !in 200..299) throw FetchException("HTTP $code $body")
    return try {
      val o = JSONObject(body)
      Response(
        latestVersion = o.getString("latest_version"),
        downloadUrl = if (o.has("download_url") && !o.isNull("download_url")) o.optString("download_url") else null,
        sha256 = if (o.has("sha256") && !o.isNull("sha256")) o.optString("sha256") else null,
      )
    } catch (e: Exception) {
      throw FetchException("Response was not valid JSON.")
    }
  }
}

object RecipeByBarcodeFetch {
  data class RecipeBody(val temp: Int, val timeSec: Int)
  data class RecipeResponse(val recipeName: String, val recipeBody: RecipeBody, val version: String?)

  data class FetchResult(val response: RecipeResponse, val usedEmbeddedTable: Boolean)

  class FetchException(message: String) : Exception(message)

  fun fetch(baseURL: String, barcode: String): FetchResult {
    val trimmed = barcode.trim()
    if (trimmed.isEmpty()) throw FetchException("Enter a scanned code first.")
    EmbeddedRecipeCatalog.responseForKey(trimmed)?.let { r ->
      return FetchResult(response = r, usedEmbeddedTable = true)
    }
    val base = normalizedBase(baseURL) ?: throw FetchException("Set API base URL (same as firmware check / VV Air).")
    val enc = URLEncoder.encode(trimmed, StandardCharsets.UTF_8.name()).replace("+", "%20")
    val url = "$base/airfryer/recipes/by-barcode/$enc"
    val (code, body) = httpGetJson(url)
    if (code !in 200..299) throw FetchException("HTTP $code $body")
    val r = try {
      val o = JSONObject(body)
      val bodyObj = o.getJSONObject("recipe_body")
      RecipeResponse(
        recipeName = o.getString("recipe_name"),
        recipeBody = RecipeBody(
          temp = bodyObj.getInt("temp"),
          timeSec = bodyObj.getInt("time_sec"),
        ),
        version = if (o.isNull("version")) null else o.optString("version"),
      )
    } catch (e: Exception) {
      throw FetchException("Response was not valid JSON.")
    }
    return FetchResult(response = r, usedEmbeddedTable = false)
  }
}
