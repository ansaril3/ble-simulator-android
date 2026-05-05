package com.vv.air.blesimulator

/**
 * Firmware-style embedded barcode/SKU → recipe rows (matches iOS SimulatorEmbeddedRecipeCatalog).
 */
object EmbeddedRecipeCatalog {
  private data class Row(
    val barcodeOrSku: String,
    val recipeName: String,
    val tempC: Int,
    val timeSec: Int,
    val version: String,
  )

  private val rows = listOf(
    Row(
      barcodeOrSku = "1",
      recipeName = "Embedded catalog (code 1)",
      tempC = 175,
      timeSec = 900,
      version = "1.0-embedded",
    ),
  )

  fun responseForKey(key: String): RecipeByBarcodeFetch.RecipeResponse? {
    val k = key.trim()
    val row = rows.firstOrNull { it.barcodeOrSku == k } ?: return null
    return RecipeByBarcodeFetch.RecipeResponse(
      recipeName = row.recipeName,
      recipeBody = RecipeByBarcodeFetch.RecipeBody(temp = row.tempC, timeSec = row.timeSec),
      version = row.version,
    )
  }
}
