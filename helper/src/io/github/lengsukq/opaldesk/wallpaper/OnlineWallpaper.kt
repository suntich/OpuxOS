package io.github.lengsukq.opaldesk.wallpaper

import androidx.annotation.StringRes
import io.github.lengsukq.opaldesk.R

// Pin both variants. Changing a file or moving a branch must not change the catalog on a shipped device.
private const val REPOSITORY = "https://raw.githubusercontent.com/lengsukq/OpalDesk/eb1f85c9fab34f8ec522765ea509d306607330b1"

internal data class WallpaperAsset(
    val url: String,
    val width: Int,
    val height: Int,
    val bytes: Int,
    val sha256: String,
)

/**
 * All photographs are NPS works marked PD-USGov-NPS on Wikimedia Commons.
 * Keep IDs immutable: workspace slots save these, not arbitrary remote URLs.
 * The pinned resource revision also contains manifest.json with the complete provenance.
 */
internal enum class OnlineWallpaper(
    val id: String,
    @param:StringRes val title: Int,
    val credit: String,
    originalWidth: Int, originalHeight: Int, originalBytes: Int, originalHash: String,
    thumbHeight: Int, thumbBytes: Int, thumbHash: String,
    sourceFile: String,
) {
    SWIFTCURRENT(
        "swiftcurrent", R.string.online_wallpaper_swiftcurrent, "Tim Rains / NPS",
        3500, 2500, 7471058, "508f22de399b0db1d9d24774f97ee08db1049f84c6e056306d6cbfb768ed73ce",
        357, 49375, "1888fdd5ce9cbced3a8a483c83b0fd73ecbec414ec8ecda82b70c8b0572f4c4b",
        "Sunrise_at_Many_Glacier_(995eb22d-1dd8-b71b-0bef-cb8eeaf1a0f5).jpg",
    ),
    MEDANO(
        "medano", R.string.online_wallpaper_medano, "Patrick Myers / NPS",
        3879, 2710, 3705035, "8616b6ead1f62272ebc8b0c42e687c4335b4c48fe9a199c3a708f223dfd25230",
        349, 34794, "877372b057c9315a60e4ca12091d65047fd26bc8e35f2665dc5c72bef8a5a58a",
        "Sunset_over_the_Dunes_(53849501124).jpg",
    ),
    PEBBLE_CREEK(
        "pebble-creek", R.string.online_wallpaper_pebble_creek, "Jim Peaco / NPS",
        5184, 3456, 8568900, "4f746cc653c3bd9c3687f3c64894842efd3f403ff904b2cd9cadb5759937694e",
        333, 18066, "318955d8198ba49cdbba886d8ef328dd910576e3b0a321109abda1bf53b6365f",
        "Trees_silhouetted_in_morning_fog_at_Pebble_Creek_(8b7edbd7-f20a-457a-81d1-d65de2127863).jpg",
    ),
    DENALI(
        "denali", R.string.online_wallpaper_denali, "Tim Rains / NPS",
        4053, 2524, 2669714, "3bee2179aea80aa55b0238daa6e2ab0549cd2a1b28065993ce6c9d990fb4ab54",
        311, 12121, "8afece09aae2302ca86fa9919a5f7c287607c75746b308f3bc635f235dd28492",
        "Aurora_in_Denali_(98bfa86a-4e3a-4cec-b641-9dccd7377fab).jpg",
    ),
    HOLEI(
        "holei", R.string.online_wallpaper_holei, "Janice Wei / NPS",
        2400, 1600, 3579489, "e56e1ec7c7df471751a497aceda0a6746f80deaf56d107cc9bbf351ff2211649",
        333, 60624, "eccd78b3a886be430a9111dccc7bcaf8c343c2059b2ce4a0aa25829d0fd68cb4",
        "H%C5%8Dlei_Sea_Arch_bathed_in_sunrise_light_(48207244232).jpg",
    ),
    RAINIER(
        "rainier", R.string.online_wallpaper_rainier, "National Park Service",
        2032, 1354, 806857, "4edc073a4b2c3b984b9b9eca6c8063dcc397b025354fc9566e03592203079213",
        333, 30634, "c8fe0cd0bf6c2bb81d711c4f7a4baff231665d059c0d8cfbb132f7cd0c79e3ed",
        "Mount_Rainier_sunset_and_clouds.jpg",
    ),
    HOWE_RIDGE(
        "howe-ridge", R.string.online_wallpaper_howe_ridge, "Jacob W. Frank / NPS",
        5760, 3840, 12400109, "d7c6b0cb5575f4221ee1a2e74ded919d10fd0a7af2b9e3573b75136d8b1ba209",
        333, 25392, "3898ac013543eb26ad81be027f7503ad75a0f04592a09f83952f8af52b7fd81b",
        "Pastel_Sunrise_over_Howe_Ridge_(25711252203).jpg",
    ),
    CRATER_LAKE(
        "crater-lake", R.string.online_wallpaper_crater_lake, "National Park Service",
        3648, 2736, 6005263, "59a90cfd62c0ef6756aff9fc0de503d5489365835de89f8738bb49f8a9766fb4",
        375, 48222, "fef567687051533d17dee6bfbff0f20cdbd9cde2b77f6946f821619cf9423261",
        "Crater_Lake_in_Summer.jpg",
    ),
    BALANCED_ROCK(
        "balanced-rock", R.string.online_wallpaper_balanced_rock, "Marty Tow / NPS",
        6000, 4000, 7311714, "6764db864370266b791f66cd5e0aeafde8de1a808a2b4c6070c6df5f8896d5ab",
        333, 17418, "5f39284f3b465eb6fa3816a3ef5a5ff983255490f3c411d5a7c287e278349d38",
        "Balanced_Rock_at_sunset_(35509229652).jpg",
    ),
    SMOKIES(
        "smokies", R.string.online_wallpaper_smokies, "National Park Service",
        3840, 1920, 1205417, "a03f201c3b950f23831371d4f3e99dbfa3193d7cda76210f8badff06ff196a59",
        250, 31559, "016e25f5fa5c0270c16cef364ca280acab9f8bd01c1bcd2f82bd4d354bcd4f7d",
        "Views_from_the_walkway_to_Clingmans_Dome_Tower_(4b006749-e564-496e-a32c-f69932d039a7).jpg",
    ),
    TATOOSH(
        "tatoosh", R.string.online_wallpaper_tatoosh, "Steve Redman / NPS",
        2560, 1920, 2470696, "c69ae8fcc78eb2795f6e18431c83c75ef9b6c7449322640a449e633b89bdd326",
        375, 73185, "e54dd0b16d9940caf2ec9291f53d7ab90e97b12fd3eaa6ce8362309cc8f779c4",
        "Sunset_light_on_Tatoosh_Range._Viewed_from_Skyline_trail_with_trees_and_flower_meadow_(paintbrush,_lousewort,_daisy,_etc)_(f38c94a22f164c28831924c5a850c6ae).JPG",
    ),
    SUNBEAM(
        "sunbeam", R.string.online_wallpaper_sunbeam, "Steve Redman / NPS",
        2560, 1920, 1101765, "be1bb80d5bc8e7037bc03e59c1f93852dddfb6928ab8f4132d100d4a808865df",
        375, 60404, "511f3ec4774eb8938865438ee82d7b61c95925f195449574270692482ad5fde7",
        "Sunbeam_through_forest._Nov_2009_(5324b2f663264b1da07a0538acc73ef2).JPG",
    ),
    MCDONALD(
        "mcdonald", R.string.online_wallpaper_mcdonald, "Glacier National Park / NPS",
        6016, 4000, 11076102, "0bb11365edeb5f4bd19316e0cc1eb88e37289b21610735429a631a9271410cf6",
        333, 44290, "9215499362d008cf54167e7756f3136846f2783fc0855e2d81c99ba3251cde09",
        "Sunrise_at_Lake_McDonald_(50248930332).jpg",
    ),
    BOREAL(
        "boreal", R.string.online_wallpaper_boreal, "Tim Rains / NPS",
        4288, 2848, 4000436, "3380b169c328dd23a9ed4e991581c02185e09783cb1fb28b447c4c891f4282a1",
        332, 17922, "4c5059b7d1dd793c5c004b6d67352bf02077c98b0d642b79db8f21b879fa4e58",
        "Aurora_over_the_boreal_forest_(57be20e1-a3cf-453e-9632-2d38df39b643).jpg",
    );

    val source = "https://commons.wikimedia.org/wiki/File:$sourceFile"
    val original = WallpaperAsset("$REPOSITORY/originals/$id.jpg", originalWidth, originalHeight, originalBytes, originalHash)
    val thumbnail = WallpaperAsset("$REPOSITORY/thumbnails/$id.jpg", 500, thumbHeight, thumbBytes, thumbHash)
}
