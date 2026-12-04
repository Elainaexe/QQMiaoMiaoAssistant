package com.miaomiao.assistant.ui

/** Semantic colours shared by the two editions. All presets use readable, light surfaces. */
data class AppPalette(
    val id: String, val name: String, val description: String,
    val canvas: String, val header: String, val soft: String, val accent: String, val primary: String,
    val border: String, val track: String,
    val ink: String = "#4A3B32", val muted: String = "#77695F"
) {
    /** Semantic status colours follow the surface brightness, independently of accent hue. */
    fun statusColors(error: Boolean): StatusColors {
        val rgb = canvas.removePrefix("#").toLong(16)
        val luminance = listOf(16,8,0).map { shift ->
            val s = ((rgb shr shift) and 255) / 255.0
            if (s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055,2.4)
        }.let { it[0]*0.2126 + it[1]*0.7152 + it[2]*0.0722 }
        return if (luminance < 0.179) {
            if (error) StatusColors("#FFB4AB","#5C2522") else StatusColors("#FFD98B","#493700")
        } else {
            if (error) StatusColors("#96231C","#FFE8E4") else StatusColors("#99600C","#FFF4D2")
        }
    }
    fun resolve(legacy: String): String = when (legacy.uppercase()) {
        "#FFFBF7" -> canvas
        "#FFE8D7", "#FFFFE8C2", "#FFF0E6" -> header
        "#FFF1E7", "#F7EFE8", "#F4EEE8", "#FFFAF6", "#F6F4F2", "#FFF1EA" -> soft
        "#A9472A", "#FF8A65", "#A6532B", "#DF895D" -> accent
        "#B95535" -> primary
        "#EADDD2", "#E8C5B2", "#EFE7E0", "#E7E1DC" -> border
        "#E7C8B4" -> track
        "#4A3B32", "#6D4C41" -> ink
        "#77695F", "#9B8B80", "#7D716B", "#6E625B" -> muted
        "#F1ECE7", "#FFF1ECE8" -> "#EEEFF1"
        "#B8AAA0" -> "#92949A"
        "#224A3B32" -> "#22" + ink.removePrefix("#")
        else -> legacy
    }
}

data class StatusColors(val foreground: String, val background: String)

object AppPalettes {
    val all = listOf(
        AppPalette("warm", "暖橙奶油", "熟悉的温暖色调", "#FFFBF7", "#FFE8D7", "#FFF1E7", "#A9472A", "#B95535", "#EADDD2", "#E7C8B4"),
        AppPalette("ocean", "海盐蓝", "清爽、明亮的蓝色", "#F7FAFF", "#DFEBFF", "#EDF3FF", "#285A9D", "#3268B0", "#CDDCEE", "#B6CCE8", "#27384D", "#626F80"),
        AppPalette("mint", "薄荷绿", "柔和安静的绿色", "#F7FCF9", "#DCF1E5", "#EAF6EE", "#246748", "#2D7755", "#CCE2D5", "#B1D6C2", "#293E33", "#62746A"),
        AppPalette("lilac", "薰衣紫", "轻盈的淡紫色", "#FBF9FF", "#EBE2FA", "#F3EDFC", "#704599", "#7D50A8", "#DED1ED", "#CDB7E3", "#3D304C", "#72657F"),
        AppPalette("rose", "樱花粉", "温柔的玫瑰色", "#FFF9FB", "#FBE0EA", "#FDEDF3", "#9B3E62", "#AC4B70", "#EED0DD", "#E5B3C7", "#4B303B", "#806673"),
        AppPalette("stone", "浅石灰", "简洁的中性色", "#FAFAFA", "#E8EAED", "#F0F1F3", "#4F5968", "#596575", "#D8DCE2", "#BEC5CF", "#303640", "#69717D"),
        AppPalette("ice", "冰川青", "通透的浅青色", "#F5FCFF", "#D9F0F8", "#E9F7FC", "#21647D", "#296E88", "#C5E1EB", "#A9D1DF", "#283D46", "#5C717B"),
        AppPalette("teal", "湖水碧", "清凉的蓝绿色", "#F5FCFB", "#D6EFEC", "#E7F7F3", "#21675F", "#28746B", "#C5E2DC", "#A5D2C8", "#293E3B", "#5E736F"),
        AppPalette("jade", "竹叶翠", "带着草木气息的绿色", "#F8FCF5", "#E1EFD5", "#EFF6E8", "#486832", "#54753C", "#D2E1C5", "#BDD0A9", "#323E2C", "#68715E"),
        AppPalette("olive", "橄榄枝", "柔和的灰绿色", "#FCFCF5", "#ECECCE", "#F4F4E6", "#626528", "#6C7031", "#DEDFC0", "#CDCEA3", "#3C3D2B", "#71715D"),
        AppPalette("lemon", "柠檬糖", "明亮轻快的浅黄色", "#FFFDF4", "#FFF0BE", "#FFF7DE", "#80601C", "#896826", "#EBDDB7", "#DDCA92", "#443A28", "#796C54"),
        AppPalette("amber", "琥珀金", "沉静温暖的金色", "#FFFBF4", "#F8E5BF", "#FCF1DC", "#86531D", "#95602A", "#E9D6B3", "#D9BD8C", "#463729", "#7B6A58"),
        AppPalette("peach", "蜜桃杏", "轻柔的杏桃色", "#FFFAF6", "#FFE0CC", "#FFF0E5", "#9A482C", "#A65133", "#EDD1BF", "#E0B79F", "#49362C", "#7C685D"),
        AppPalette("coral", "珊瑚红", "活泼的浅珊瑚色", "#FFF8F7", "#FCDDD7", "#FCECE8", "#A13F38", "#AD4D44", "#ECCDC6", "#DFAFA6", "#4B3330", "#806561"),
        AppPalette("berry", "莓果红", "柔软的莓果色", "#FFF8FB", "#F4DDE9", "#F9ECF3", "#963D6C", "#A24778", "#E5C9D9", "#D7A9C4", "#483040", "#7D6272"),
        AppPalette("grape", "葡萄雾", "带一点灰调的紫色", "#FCF9FE", "#EBDDF1", "#F4EBF8", "#79488D", "#85539A", "#DDCBE5", "#CBB0D7", "#423149", "#76657D"),
        AppPalette("indigo", "鸢尾蓝", "安静的蓝紫色", "#F9FAFF", "#E1E4FA", "#EEF0FD", "#4E559A", "#5A62A8", "#CFD3EC", "#B8BEE2", "#30364B", "#656C80"),
        AppPalette("cocoa", "可可拿铁", "温暖朴素的咖啡色", "#FCFAF7", "#EDE1D5", "#F5EEE6", "#79553D", "#886247", "#DECEC0", "#CDB5A0", "#40352D", "#75695E")
    )
    fun find(id: String?): AppPalette = all.firstOrNull { it.id == id } ?: all.first()
    fun effective(globalId: String?, chatId: String?, chatScope: Boolean): AppPalette =
        if (chatScope) all.firstOrNull { it.id == chatId } ?: find(globalId) else find(globalId)
}
