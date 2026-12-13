package com.example.atvplayer

import java.util.Locale

object LogoResolver {
    private val byKeyword: List<Pair<String, String>> = listOf(
        "cctv-1" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv1.png",
        "cctv-2" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv2.png",
        "cctv-3" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv3.png",
        "cctv-4" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv4.png",
        "cctv-5" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv5.png",
        "cctv-6" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv6.png",
        "cctv-7" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv7.png",
        "cctv-8" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv8.png",
        "cctv-9" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv9.png",
        "cctv-10" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv10.png",
        "cctv-11" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv11.png",
        "cctv-12" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv12.png",
        "cctv-13" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv13.png",
        "cctv-14" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv14.png",
        "cctv-15" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv15.png",
        "cctv-16" to "https://p3.img.cctvpic.com/photoAlbum/templet/common/DEPA1638437645388749/cctv16.png",
        "北京卫视" to "https://upload.wikimedia.org/wikipedia/commons/thumb/4/45/BTV_logo.svg/512px-BTV_logo.svg.png",
        "江苏卫视" to "https://upload.wikimedia.org/wikipedia/commons/thumb/7/7c/Jiangsu_Television_logo.svg/512px-Jiangsu_Television_logo.svg.png",
        "凤凰" to "https://upload.wikimedia.org/wikipedia/commons/thumb/3/3e/Phoenix_TV_logo.svg/512px-Phoenix_TV_logo.svg.png",
        "tvbs" to "https://upload.wikimedia.org/wikipedia/commons/thumb/9/9b/TVBS_logo.svg/512px-TVBS_logo.svg.png",
        "台视" to "https://upload.wikimedia.org/wikipedia/commons/thumb/8/8a/TTV_logo.svg/512px-TTV_logo.svg.png",
        "三立" to "https://upload.wikimedia.org/wikipedia/commons/thumb/2/2d/SET_TV_logo.svg/512px-SET_TV_logo.svg.png",
        "中视" to "https://upload.wikimedia.org/wikipedia/commons/thumb/6/63/CTV_logo_%28Taiwan%29.svg/512px-CTV_logo_%28Taiwan%29.svg.png",
        "公视" to "https://upload.wikimedia.org/wikipedia/commons/thumb/5/5d/PTS_logo.svg/512px-PTS_logo.svg.png"
    )

    fun resolve(channel: Channel): String {
        val explicitLogo = channel.logo.trim()
        if (explicitLogo.isNotEmpty()) {
            return if (explicitLogo.startsWith("//")) "https:$explicitLogo" else explicitLogo
        }

        val target = "${channel.tvgId} ${channel.name}".lowercase(Locale.ROOT)
        for ((keyword, url) in byKeyword) {
            if (target.contains(keyword)) {
                return url
            }
        }
        return ""
    }
}
