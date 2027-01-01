package com.macam.edit

import org.json.JSONArray
import org.json.JSONObject

/** Réglages locaux d'un masque (unités Lightroom : −100…+100, exposition en IL). */
class Local {
    var exposure = 0f; var contrast = 0f; var highlights = 0f; var shadows = 0f
    var temp = 0f; var tint = 0f; var saturation = 0f; var clarity = 0f; var sharpness = 0f
    /** Flou d'objectif 0…100 (arrière-plan flou par masque). */
    var blur = 0f
    var whites = 0f; var blacks = 0f; var texture = 0f; var dehaze = 0f; var noise = 0f

    fun toJson() = JSONObject().apply {
        put("exposure", exposure); put("contrast", contrast); put("highlights", highlights); put("shadows", shadows)
        put("temp", temp); put("tint", tint); put("saturation", saturation); put("clarity", clarity)
        put("sharpness", sharpness); put("blur", blur)
        put("whites", whites); put("blacks", blacks); put("texture", texture); put("dehaze", dehaze); put("noise", noise)
    }

    companion object {
        fun fromJson(j: JSONObject) = Local().apply {
            fun f(k: String) = j.optDouble(k, 0.0).toFloat()
            exposure = f("exposure"); contrast = f("contrast"); highlights = f("highlights"); shadows = f("shadows")
            temp = f("temp"); tint = f("tint"); saturation = f("saturation"); clarity = f("clarity")
            sharpness = f("sharpness"); blur = f("blur")
            whites = f("whites"); blacks = f("blacks"); texture = f("texture"); dehaze = f("dehaze"); noise = f("noise")
        }
    }
}

/**
 * Masque de retouche locale, en coordonnées normalisées du cadre redressé (avant recadrage).
 * LINEAR : dégradé de (x0,y0) → (x1,y1). RADIAL : centre (x0,y0), demi-axes (x1,y1). BRUSH : traits.
 * Une plage de luminance ou de couleur peut restreindre la forme.
 */
class Mask(var type: Type = Type.RADIAL) {
    enum class Type { ALL, LINEAR, RADIAL, BRUSH }
    var name = ""
    var x0 = 0.5f; var y0 = 0.5f; var x1 = 0.25f; var y1 = 0.25f
    var feather = 50f
    var invert = false
    /** Traits de pinceau : x, y, rayon (relatif à la largeur), +1 ajoute / −1 efface. */
    val strokes = ArrayList<FloatArray>()
    var lumaOn = false; var lumaMin = 0f; var lumaMax = 1f; var lumaSmooth = 0.1f
    var colorOn = false; var hue = 0f; var hueRange = 30f
    /** Carte automatique (ciel, personnes) en basse définition sur le cadre redressé, valeurs 0…255. */
    var map: ByteArray? = null; var mapW = 0; var mapH = 0
    var local = Local()

    fun toJson() = JSONObject().apply {
        put("type", type.name); put("name", name)
        put("x0", x0); put("y0", y0); put("x1", x1); put("y1", y1); put("feather", feather); put("invert", invert)
        put("strokes", JSONArray().apply { strokes.forEach { s -> put(JSONArray().apply { s.forEach { put(it.toDouble()) } }) } })
        put("lumaOn", lumaOn); put("lumaMin", lumaMin); put("lumaMax", lumaMax); put("lumaSmooth", lumaSmooth)
        put("colorOn", colorOn); put("hue", hue); put("hueRange", hueRange)
        put("local", local.toJson())
        map?.let { put("map", java.util.Base64.getEncoder().encodeToString(it)); put("mapW", mapW); put("mapH", mapH) }
    }

    companion object {
        fun fromJson(j: JSONObject) = Mask(runCatching { Type.valueOf(j.getString("type")) }.getOrDefault(Type.RADIAL)).apply {
            fun f(k: String, d: Double = 0.0) = j.optDouble(k, d).toFloat()
            name = j.optString("name"); x0 = f("x0", .5); y0 = f("y0", .5); x1 = f("x1", .25); y1 = f("y1", .25)
            feather = f("feather", 50.0); invert = j.optBoolean("invert")
            j.optJSONArray("strokes")?.let { a -> for (i in 0 until a.length()) a.getJSONArray(i).let { s -> strokes += FloatArray(s.length()) { s.getDouble(it).toFloat() } } }
            lumaOn = j.optBoolean("lumaOn"); lumaMin = f("lumaMin"); lumaMax = f("lumaMax", 1.0); lumaSmooth = f("lumaSmooth", .1)
            colorOn = j.optBoolean("colorOn"); hue = f("hue"); hueRange = f("hueRange", 30.0)
            j.optJSONObject("local")?.let { local = Local.fromJson(it) }
            j.optString("map", "").takeIf { it.isNotEmpty() }?.let { map = java.util.Base64.getDecoder().decode(it); mapW = j.optInt("mapW"); mapH = j.optInt("mapH") }
        }
    }
}

/** Correction de tache : destination (x,y), source (sx,sy), rayon relatif à la largeur, coordonnées du cadre redressé. */
class Spot(var x: Float, var y: Float, var sx: Float, var sy: Float, var r: Float, var clone: Boolean = false) {
    fun toJson() = JSONArray().put(x.toDouble()).put(y.toDouble()).put(sx.toDouble()).put(sy.toDouble()).put(r.toDouble()).put(clone)
}

/** Tous les réglages d'une retouche, non destructifs (la photo d'origine n'est jamais modifiée). */
class Params {
    // Lumière
    var exposure = 0f; var contrast = 0f; var highlights = 0f; var shadows = 0f; var whites = 0f; var blacks = 0f
    // Couleur
    var temp = 0f; var tint = 0f; var vibrance = 0f; var saturation = 0f
    // Présence
    var texture = 0f; var clarity = 0f; var dehaze = 0f
    /** Courbes : 0 = RVB, 1 = R, 2 = V, 3 = B ; points (x,y) dans [0,1], triés. */
    val curves = Array(4) { arrayListOf(0f to 0f, 1f to 1f) }
    /** TSL sur 8 couleurs (rouge, orange, jaune, vert, turquoise, bleu, violet, magenta) × (teinte, saturation, luminance). */
    val hsl = FloatArray(24)
    /** Étalonnage : ombres, tons moyens, hautes lumières, global × (teinte 0…360, saturation 0…100, luminance −100…100). */
    val grade = FloatArray(12)
    var gradeBlending = 50f; var gradeBalance = 0f
    // Détails
    var sharpen = 0f; var sharpenDetail = 25f; var sharpenMasking = 0f
    var nrLuma = 0f; var nrColor = 0f
    // Optique
    var distortion = 0f; var defringe = 0f
    // Effets
    var vignette = 0f; var vignetteMid = 50f; var vignetteFeather = 50f
    var grain = 0f; var grainSize = 25f
    // Géométrie : quarts de tour, miroir, redressement (degrés), recadrage normalisé dans le cadre redressé.
    var rot90 = 0; var flipH = false; var angle = 0f
    var cropL = 0f; var cropT = 0f; var cropR = 1f; var cropB = 1f
    // Profil / table de couleurs (look, import .cube, correspondance de couleur).
    var lutName = ""; var lutSize = 0; var lut: FloatArray? = null; var lutAmount = 100f
    // Transformation (perspective) : −100…+100.
    var perspV = 0f; var perspH = 0f; var perspScale = 100f; var perspAspect = 0f; var perspX = 0f; var perspY = 0f
    // Vignetage de l'objectif (correction, avant recadrage).
    var lensVignette = 0f
    // Noir et blanc : mélange des 8 couleurs.
    var bw = false
    val bwMix = FloatArray(8)
    // Calibration : teinte des ombres, puis teinte et saturation des primaires R, V, B.
    var calShadowTint = 0f
    val calib = FloatArray(6)
    // Courbe paramétrique : hautes lumières, clairs, foncés, ombres.
    val paramCurve = FloatArray(4)
    /** Yeux rouges : x, y, rayon (relatif à la largeur) dans le cadre redressé. */
    val redEyes = ArrayList<FloatArray>()
    /** Suppression d'objets (remplissage intelligent) : traits x, y, rayon. */
    val removals = ArrayList<FloatArray>()
    val masks = ArrayList<Mask>()
    val spots = ArrayList<Spot>()

    fun hasCrop() = cropL > 0f || cropT > 0f || cropR < 1f || cropB < 1f

    fun copy(): Params = fromJson(toJson())

    fun toJson(): JSONObject = JSONObject().apply {
        put("v", 1)
        for ((k, v) in scalars()) put(k, v.toDouble())
        put("rot90", rot90); put("flipH", flipH)
        put("curves", JSONArray().apply { curves.forEach { c -> put(JSONArray().apply { c.forEach { (x, y) -> put(x.toDouble()); put(y.toDouble()) } }) } })
        put("hsl", JSONArray().apply { hsl.forEach { put(it.toDouble()) } })
        put("grade", JSONArray().apply { grade.forEach { put(it.toDouble()) } })
        put("lutName", lutName); put("lutSize", lutSize)
        lut?.let { l -> put("lut", java.util.Base64.getEncoder().encodeToString(java.nio.ByteBuffer.allocate(l.size * 4).apply { asFloatBuffer().put(l) }.array())) }
        put("bw", bw)
        fun arr(a: FloatArray) = JSONArray().apply { a.forEach { put(it.toDouble()) } }
        put("bwMix", arr(bwMix)); put("calib", arr(calib)); put("paramCurve", arr(paramCurve))
        put("redEyes", JSONArray().apply { redEyes.forEach { put(arr(it)) } })
        put("removals", JSONArray().apply { removals.forEach { put(arr(it)) } })
        put("masks", JSONArray().apply { masks.forEach { put(it.toJson()) } })
        put("spots", JSONArray().apply { spots.forEach { put(it.toJson()) } })
    }

    /** Réglages numériques simples, par nom (sert aussi au copier-coller et aux préréglages). */
    fun scalars(): Map<String, Float> = linkedMapOf(
        "exposure" to exposure, "contrast" to contrast, "highlights" to highlights, "shadows" to shadows, "whites" to whites,
        "blacks" to blacks, "temp" to temp, "tint" to tint, "vibrance" to vibrance, "saturation" to saturation,
        "texture" to texture, "clarity" to clarity, "dehaze" to dehaze, "gradeBlending" to gradeBlending, "gradeBalance" to gradeBalance,
        "sharpen" to sharpen, "sharpenDetail" to sharpenDetail, "sharpenMasking" to sharpenMasking, "nrLuma" to nrLuma, "nrColor" to nrColor,
        "distortion" to distortion, "defringe" to defringe, "vignette" to vignette, "vignetteMid" to vignetteMid,
        "vignetteFeather" to vignetteFeather, "grain" to grain, "grainSize" to grainSize, "angle" to angle,
        "cropL" to cropL, "cropT" to cropT, "cropR" to cropR, "cropB" to cropB, "lutAmount" to lutAmount,
        "perspV" to perspV, "perspH" to perspH, "perspScale" to perspScale, "perspAspect" to perspAspect, "perspX" to perspX,
        "perspY" to perspY, "lensVignette" to lensVignette, "calShadowTint" to calShadowTint,
    )

    fun setScalar(k: String, v: Float) {
        when (k) {
            "exposure" -> exposure = v; "contrast" -> contrast = v; "highlights" -> highlights = v; "shadows" -> shadows = v
            "whites" -> whites = v; "blacks" -> blacks = v; "temp" -> temp = v; "tint" -> tint = v; "vibrance" -> vibrance = v
            "saturation" -> saturation = v; "texture" -> texture = v; "clarity" -> clarity = v; "dehaze" -> dehaze = v
            "gradeBlending" -> gradeBlending = v; "gradeBalance" -> gradeBalance = v; "sharpen" -> sharpen = v
            "sharpenDetail" -> sharpenDetail = v; "sharpenMasking" -> sharpenMasking = v; "nrLuma" -> nrLuma = v; "nrColor" -> nrColor = v
            "distortion" -> distortion = v; "defringe" -> defringe = v; "vignette" -> vignette = v; "vignetteMid" -> vignetteMid = v
            "vignetteFeather" -> vignetteFeather = v; "grain" -> grain = v; "grainSize" -> grainSize = v; "angle" -> angle = v
            "cropL" -> cropL = v; "cropT" -> cropT = v; "cropR" -> cropR = v; "cropB" -> cropB = v; "lutAmount" -> lutAmount = v
            "perspV" -> perspV = v; "perspH" -> perspH = v; "perspScale" -> perspScale = v; "perspAspect" -> perspAspect = v
            "perspX" -> perspX = v; "perspY" -> perspY = v; "lensVignette" -> lensVignette = v; "calShadowTint" -> calShadowTint = v
        }
    }

    /** Copie les réglages globaux (sans géométrie, masques ni taches) : « coller les réglages » sur une autre photo. */
    fun pasteLook(from: Params) {
        val geo = setOf("angle", "cropL", "cropT", "cropR", "cropB", "perspV", "perspH", "perspScale", "perspAspect", "perspX", "perspY")
        from.scalars().forEach { (k, v) -> if (k !in geo) setScalar(k, v) }
        for (i in 0 until 4) { curves[i].clear(); curves[i].addAll(from.curves[i]) }
        from.hsl.copyInto(hsl); from.grade.copyInto(grade)
        bw = from.bw; from.bwMix.copyInto(bwMix); from.calib.copyInto(calib); from.paramCurve.copyInto(paramCurve)
        lutName = from.lutName; lutSize = from.lutSize; lut = from.lut?.copyOf()
    }

    companion object {
        fun fromJson(j: JSONObject): Params = Params().apply {
            for (k in scalars().keys) if (j.has(k)) setScalar(k, j.getDouble(k).toFloat())
            rot90 = j.optInt("rot90"); flipH = j.optBoolean("flipH")
            j.optJSONArray("curves")?.let { a ->
                for (i in 0 until minOf(4, a.length())) {
                    val c = a.getJSONArray(i); curves[i].clear()
                    for (p in 0 until c.length() / 2) curves[i] += c.getDouble(2 * p).toFloat() to c.getDouble(2 * p + 1).toFloat()
                }
            }
            j.optJSONArray("hsl")?.let { a -> for (i in 0 until minOf(24, a.length())) hsl[i] = a.getDouble(i).toFloat() }
            j.optJSONArray("grade")?.let { a -> for (i in 0 until minOf(12, a.length())) grade[i] = a.getDouble(i).toFloat() }
            lutName = j.optString("lutName"); lutSize = j.optInt("lutSize")
            j.optString("lut", "").takeIf { it.isNotEmpty() }?.let { s ->
                val fb = java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(s)).asFloatBuffer()
                lut = FloatArray(fb.remaining()).also { fb.get(it) }
            }
            bw = j.optBoolean("bw")
            fun fill(k: String, a: FloatArray) { j.optJSONArray(k)?.let { x -> for (i in 0 until minOf(a.size, x.length())) a[i] = x.getDouble(i).toFloat() } }
            fill("bwMix", bwMix); fill("calib", calib); fill("paramCurve", paramCurve)
            fun list(k: String, out: ArrayList<FloatArray>) { j.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) a.getJSONArray(i).let { s -> out += FloatArray(s.length()) { s.getDouble(it).toFloat() } } } }
            list("redEyes", redEyes); list("removals", removals)
            j.optJSONArray("masks")?.let { a -> for (i in 0 until a.length()) masks += Mask.fromJson(a.getJSONObject(i)) }
            j.optJSONArray("spots")?.let { a ->
                for (i in 0 until a.length()) a.getJSONArray(i).let { s ->
                    spots += Spot(s.getDouble(0).toFloat(), s.getDouble(1).toFloat(), s.getDouble(2).toFloat(), s.getDouble(3).toFloat(), s.getDouble(4).toFloat(), s.optBoolean(5))
                }
            }
        }
    }
}
