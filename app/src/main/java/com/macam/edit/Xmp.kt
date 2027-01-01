package com.macam.edit

/** Lecture et écriture des réglages Camera Raw / Lightroom (.xmp). Les rendus restent approchés, pas identiques. */
object Xmp {
    private val COLORS = listOf("Red", "Orange", "Yellow", "Green", "Aqua", "Blue", "Purple", "Magenta")
    private val ZONES = listOf("Shadow", "Midtone", "Highlight", "Global")

    private fun value(xmp: String, name: String): Float? {
        Regex("crs:$name\\s*=\\s*\"([^\"]*)\"").find(xmp)?.let { return it.groupValues[1].trim().toFloatOrNull() }
        Regex("<crs:$name>([^<]*)</crs:$name>").find(xmp)?.let { return it.groupValues[1].trim().toFloatOrNull() }
        return null
    }

    private fun curve(xmp: String, name: String): List<Pair<Float, Float>>? {
        val seq = Regex("<crs:$name>\\s*<rdf:Seq>(.*?)</rdf:Seq>", RegexOption.DOT_MATCHES_ALL).find(xmp)?.groupValues?.get(1) ?: return null
        val pts = Regex("<rdf:li>\\s*([0-9.]+)\\s*,\\s*([0-9.]+)\\s*</rdf:li>").findAll(seq).map { it.groupValues[1].toFloat() / 255f to it.groupValues[2].toFloat() / 255f }.toList()
        return pts.takeIf { it.size >= 2 }
    }

    fun parse(xmp: String): Params = Params().apply {
        fun set(k: String, vararg names: String) { for (n in names) value(xmp, n)?.let { setScalar(k, it); return } }
        set("exposure", "Exposure2012", "Exposure"); set("contrast", "Contrast2012", "Contrast")
        set("highlights", "Highlights2012", "HighlightRecovery"); set("shadows", "Shadows2012", "Shadows")
        set("whites", "Whites2012"); set("blacks", "Blacks2012")
        set("temp", "IncrementalTemperature"); set("tint", "IncrementalTint")
        set("vibrance", "Vibrance"); set("saturation", "Saturation")
        set("texture", "Texture"); set("clarity", "Clarity2012", "Clarity"); set("dehaze", "Dehaze")
        set("sharpen", "Sharpness"); set("sharpenDetail", "SharpenDetail"); set("sharpenMasking", "SharpenEdgeMasking")
        set("nrLuma", "LuminanceSmoothing"); set("nrColor", "ColorNoiseReduction")
        set("distortion", "LensManualDistortionAmount"); set("defringe", "DefringePurpleAmount")
        set("vignette", "PostCropVignetteAmount"); set("vignetteMid", "PostCropVignetteMidpoint"); set("vignetteFeather", "PostCropVignetteFeather")
        set("grain", "GrainAmount"); set("grainSize", "GrainSize")
        set("gradeBlending", "ColorGradeBlending"); set("gradeBalance", "ColorGradeBalance", "SplitToningBalance")
        COLORS.forEachIndexed { i, c ->
            value(xmp, "HueAdjustment$c")?.let { hsl[3 * i] = it }
            value(xmp, "SaturationAdjustment$c")?.let { hsl[3 * i + 1] = it }
            value(xmp, "LuminanceAdjustment$c")?.let { hsl[3 * i + 2] = it }
        }
        ZONES.forEachIndexed { i, z ->
            value(xmp, "ColorGrade${z}Hue")?.let { grade[3 * i] = it }
            value(xmp, "ColorGrade${z}Sat")?.let { grade[3 * i + 1] = it }
            value(xmp, "ColorGrade${z}Lum")?.let { grade[3 * i + 2] = it }
        }
        // Ancien virage partiel.
        if (grade[1] == 0f) value(xmp, "SplitToningShadowSaturation")?.let { grade[1] = it; grade[0] = value(xmp, "SplitToningShadowHue") ?: 0f }
        if (grade[7] == 0f) value(xmp, "SplitToningHighlightSaturation")?.let { grade[7] = it; grade[6] = value(xmp, "SplitToningHighlightHue") ?: 0f }
        listOf("ToneCurvePV2012", "ToneCurvePV2012Red", "ToneCurvePV2012Green", "ToneCurvePV2012Blue").forEachIndexed { i, n ->
            curve(xmp, n)?.let { curves[i].clear(); curves[i].addAll(it) }
        }
        if (xmp.contains("crs:HasCrop=\"True\"") || Regex("<crs:HasCrop>True</crs:HasCrop>").containsMatchIn(xmp)) {
            set("cropL", "CropLeft"); set("cropT", "CropTop"); set("cropR", "CropRight"); set("cropB", "CropBottom"); set("angle", "CropAngle")
        }
    }

    private fun f(v: Float) = if (v == v.toInt().toFloat()) v.toInt().toString() else "%.3f".format(java.util.Locale.US, v)
    private fun sgn(v: Float) = if (v > 0) "+${f(v)}" else f(v)

    /** Préréglage .xmp lisible par Lightroom et Camera Raw. */
    fun write(p: Params, name: String): String {
        val a = linkedMapOf(
            "crs:PresetType" to "Normal", "crs:Version" to "15.0", "crs:ProcessVersion" to "11.0",
            "crs:Exposure2012" to sgn(p.exposure), "crs:Contrast2012" to sgn(p.contrast), "crs:Highlights2012" to sgn(p.highlights),
            "crs:Shadows2012" to sgn(p.shadows), "crs:Whites2012" to sgn(p.whites), "crs:Blacks2012" to sgn(p.blacks),
            "crs:IncrementalTemperature" to sgn(p.temp), "crs:IncrementalTint" to sgn(p.tint),
            "crs:Texture" to sgn(p.texture), "crs:Clarity2012" to sgn(p.clarity), "crs:Dehaze" to sgn(p.dehaze),
            "crs:Vibrance" to sgn(p.vibrance), "crs:Saturation" to sgn(p.saturation),
            "crs:Sharpness" to f(p.sharpen), "crs:SharpenDetail" to f(p.sharpenDetail), "crs:SharpenEdgeMasking" to f(p.sharpenMasking),
            "crs:LuminanceSmoothing" to f(p.nrLuma), "crs:ColorNoiseReduction" to f(p.nrColor),
            "crs:LensManualDistortionAmount" to sgn(p.distortion), "crs:DefringePurpleAmount" to f(p.defringe),
            "crs:PostCropVignetteAmount" to sgn(p.vignette), "crs:PostCropVignetteMidpoint" to f(p.vignetteMid),
            "crs:PostCropVignetteFeather" to f(p.vignetteFeather), "crs:GrainAmount" to f(p.grain), "crs:GrainSize" to f(p.grainSize),
            "crs:ColorGradeBlending" to f(p.gradeBlending), "crs:ColorGradeBalance" to sgn(p.gradeBalance),
        )
        COLORS.forEachIndexed { i, c ->
            a["crs:HueAdjustment$c"] = sgn(p.hsl[3 * i]); a["crs:SaturationAdjustment$c"] = sgn(p.hsl[3 * i + 1]); a["crs:LuminanceAdjustment$c"] = sgn(p.hsl[3 * i + 2])
        }
        ZONES.forEachIndexed { i, z ->
            a["crs:ColorGrade${z}Hue"] = f(p.grade[3 * i]); a["crs:ColorGrade${z}Sat"] = f(p.grade[3 * i + 1]); a["crs:ColorGrade${z}Lum"] = sgn(p.grade[3 * i + 2])
        }
        if (p.hasCrop() || p.angle != 0f) {
            a["crs:HasCrop"] = "True"; a["crs:CropLeft"] = f(p.cropL); a["crs:CropTop"] = f(p.cropT)
            a["crs:CropRight"] = f(p.cropR); a["crs:CropBottom"] = f(p.cropB); a["crs:CropAngle"] = f(p.angle)
        }
        val curveNames = listOf("ToneCurvePV2012", "ToneCurvePV2012Red", "ToneCurvePV2012Green", "ToneCurvePV2012Blue")
        val curvesXml = curveNames.mapIndexed { i, n ->
            "   <crs:$n>\n    <rdf:Seq>\n" + p.curves[i].joinToString("") { (x, y) -> "     <rdf:li>${(x * 255).toInt()}, ${(y * 255).toInt()}</rdf:li>\n" } + "    </rdf:Seq>\n   </crs:$n>\n"
        }.joinToString("")
        val esc = name.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
        return buildString {
            append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"Ma Cam\">\n <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
            append("  <rdf:Description rdf:about=\"\" xmlns:crs=\"http://ns.adobe.com/camera-raw-settings/1.0/\"\n")
            a.forEach { (k, v) -> append("   $k=\"$v\"\n") }
            append("   >\n   <crs:Name>\n    <rdf:Alt>\n     <rdf:li xml:lang=\"x-default\">$esc</rdf:li>\n    </rdf:Alt>\n   </crs:Name>\n")
            append(curvesXml)
            append("  </rdf:Description>\n </rdf:RDF>\n</x:xmpmeta>\n")
        }
    }
}
