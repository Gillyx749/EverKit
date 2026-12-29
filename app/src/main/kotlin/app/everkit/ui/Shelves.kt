package app.everkit.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.everkit.R
import app.everkit.core.Knowledge
import app.everkit.core.Tool
import com.fileforge.core.Category
import com.fileforge.core.ToolSpec

// How the Tools and Knowledge pages are set out: categories that open and close, with a picture and a line about each thing.

/** One category. [part] is the heading above a run of them. */
internal class Shelf(val name: String, val part: String, val about: String, @DrawableRes val icon: Int)

internal const val MADE = "Made by you"
internal const val IN_ARTICLES = "Sums inside articles"
internal const val PHONE_FILES = "Files on this phone"
internal const val GUIDES = "Step-by-step guides"
internal val TOOL_SHELVES = listOf(
    Shelf("Everyday", "Everyday", "Calculator, converter, torch, codes and lists", R.drawable.i_apps),
    Shelf("Time and dates", "Everyday", "Timers, calendar, clocks and countdowns", R.drawable.i_schedule),
    Shelf("Journal, habits and skills", "Everyday", "Keep track of your days", R.drawable.i_menu_book),
    Shelf("Work and pay", "Everyday", "Hours, tax, rates and margins", R.drawable.i_work),
    Shelf("Media, sound and sleep", "Everyday", "Play, share, record and wind down", R.drawable.i_play_circle),
    Shelf("Measure and sensors", "Everyday", "Level, compass, ruler and live readings", R.drawable.i_sensors),
    Shelf(PHONE_FILES, "Files", "File manager and PDF reader", R.drawable.i_folder),
    Shelf("PDF files", "Files", "Join, split, sign, protect and more", R.drawable.i_picture_as_pdf),
    Shelf("Scan and read text", "Files", "Paper to PDF, and text out of pictures", R.drawable.i_document_scanner),
    Shelf("Pictures", "Files", "Convert, resize, crop and clean", R.drawable.i_image),
    Shelf("Video", "Files", "Convert, trim, shrink and join", R.drawable.i_movie),
    Shelf("Sound", "Files", "Convert, trim, join and adjust", R.drawable.i_music_note),
    Shelf("Downloads", "Files", "Save video or sound from a link", R.drawable.i_download),
    Shelf("ZIP files", "Files", "Pack and unpack", R.drawable.i_folder_zip),
    Shelf("Lock and check files", "Files", "Encrypt, decrypt and verify", R.drawable.i_lock),
    Shelf("Everyday sums", "Calculators", "Percentages, discounts, bills and trips", R.drawable.i_percent),
    Shelf("Money", "Calculators", "GST, loans, savings and super", R.drawable.i_payments),
    Shelf("Home and car", "Calculators", "Paint, tiles, concrete and running costs", R.drawable.i_home),
    Shelf("Shapes and sizes", "Calculators", "Areas, volumes and triangles", R.drawable.i_change_history),
    Shelf("Graphs and your own calculators", "Calculators", "Draw a curve or build a calculator", R.drawable.i_show_chart),
    Shelf(MADE, "Calculators", "Calculators you made", R.drawable.i_functions),
    Shelf(IN_ARTICLES, "Calculators", "They open in Knowledge, with the explanation", R.drawable.i_menu_book),
    Shelf("Internet and connections", "Technical", "Private browser, Bluetooth remote and network checks", R.drawable.i_wifi),
    Shelf("Computers and storage", "Technical", "Plan parts, drives, power and backups", R.drawable.i_memory),
    Shelf("Text, data and code", "Technical", "Check, tidy, convert and compare", R.drawable.i_data_object),
    Shelf("Electronics", "Technical", "Resistors, power, timing and wiring", R.drawable.i_electrical_services),
    Shelf("Workshop and mechanical", "Technical", "Gears, drills, threads and materials", R.drawable.i_handyman),
)
private val PACKS = mapOf(
    "Storage and backup" to Shelf("Storage and backup", "", "Drives, RAID, file systems and safe copies", R.drawable.i_save),
    "Networking" to Shelf("Networking", "", "Addresses, ports and names", R.drawable.i_router),
    "Electronics" to Shelf("Electronics", "", "Resistors, capacitors, LEDs and wire", R.drawable.i_electrical_services),
    "Connectors" to Shelf("Connectors", "", "Which pin does what", R.drawable.i_cable),
    "Commands" to Shelf("Commands", "", "Ready to copy, for Windows, Linux and Android", R.drawable.i_terminal),
    "Workshop" to Shelf("Workshop", "", "Threads, drills and materials", R.drawable.i_handyman),
)
internal fun packShelf(name: String) = PACKS[name] ?: Shelf(name, "", "", R.drawable.i_menu_book)

internal fun shelfOf(c: Category) = when (c) { Category.PDF -> "PDF files"; Category.AUDIO -> "Sound"; Category.VIDEO -> "Video"; Category.DOWNLOAD -> "Downloads"; Category.IMAGE -> "Pictures"; Category.ARCHIVE -> "ZIP files"; Category.SCAN -> "Scan and read text"; Category.SECURITY -> "Lock and check files" }

/** Matched on what the tool is called, in this order, so a tool added to the file engines later still gets a sensible picture. */
private val FILE_ICONS = listOf(
    "remove password" to R.drawable.i_lock_open, "decrypt" to R.drawable.i_lock_open, "unlock" to R.drawable.i_lock_open, "protect" to R.drawable.i_lock, "encrypt" to R.drawable.i_lock, "checksum" to R.drawable.i_verified, "redact" to R.drawable.i_visibility_off, "saniti" to R.drawable.i_cleaning_services, "metadata" to R.drawable.i_cleaning_services,
    "download" to R.drawable.i_download, "gif" to R.drawable.i_gif, "subtitle" to R.drawable.i_subtitles, "merge" to R.drawable.i_merge_type, "join" to R.drawable.i_merge_type, "interleave" to R.drawable.i_merge_type, "split" to R.drawable.i_call_split, "trim" to R.drawable.i_content_cut, "cut" to R.drawable.i_content_cut, "crop" to R.drawable.i_crop,
    "compress" to R.drawable.i_compress, "rotate" to R.drawable.i_rotate_right, "resize" to R.drawable.i_aspect_ratio, "reverse" to R.drawable.i_swap_vert, "speed" to R.drawable.i_speed, "volume" to R.drawable.i_volume_up, "loud" to R.drawable.i_volume_up, "number" to R.drawable.i_format_list_numbered, "bookmark" to R.drawable.i_bookmark, "link" to R.drawable.i_link,
    "attach" to R.drawable.i_attach_file, "embed" to R.drawable.i_attach_file, "form" to R.drawable.i_edit_note, "signature" to R.drawable.i_draw, "watermark" to R.drawable.i_draw, "highlight" to R.drawable.i_draw, "annotation" to R.drawable.i_draw, "repair" to R.drawable.i_build, "inspect" to R.drawable.i_info, "details" to R.drawable.i_info, "information" to R.drawable.i_info,
    "scan" to R.drawable.i_document_scanner, "images to pdf" to R.drawable.i_picture_as_pdf, "to pdf" to R.drawable.i_picture_as_pdf, "text" to R.drawable.i_text_fields, "delete" to R.drawable.i_delete, "remove" to R.drawable.i_delete, "organise" to R.drawable.i_list_alt, "blank" to R.drawable.i_note_add, "zip" to R.drawable.i_folder_zip,
    "to audio" to R.drawable.i_music_note, "picture" to R.drawable.i_image, "image" to R.drawable.i_image, "frame" to R.drawable.i_image, "convert" to R.drawable.i_sync_alt)
private fun iconOf(t: ToolSpec) = t.name.lowercase().let { n -> FILE_ICONS.firstOrNull { it.first in n }?.second } ?: TOOL_SHELVES.first { it.name == shelfOf(t.category) }.icon

internal val CALC_ICONS = mapOf(
    "percent-of" to R.drawable.i_percent, "percent-change" to R.drawable.i_trending_up, "discount" to R.drawable.i_sell, "unit-price" to R.drawable.i_balance, "split" to R.drawable.i_call_split, "trip" to R.drawable.i_local_gas_station, "appliance" to R.drawable.i_kitchen,
    "gst-add" to R.drawable.i_receipt_long, "gst-take" to R.drawable.i_receipt_long, "loan" to R.drawable.i_house, "card" to R.drawable.i_credit_card, "savings" to R.drawable.i_savings, "super" to R.drawable.i_elderly, "last" to R.drawable.i_hourglass_top, "goal" to R.drawable.i_flag, "extra" to R.drawable.i_trending_down,
    "yield" to R.drawable.i_house, "paint" to R.drawable.i_format_paint, "tiles" to R.drawable.i_grid_on, "concrete" to R.drawable.i_foundation, "car-cost" to R.drawable.i_directions_car, "fuel-use" to R.drawable.i_local_gas_station, "charge" to R.drawable.i_ev_station,
    "charge-out" to R.drawable.i_price_check, "price-for-margin" to R.drawable.i_sell, "discount-effect" to R.drawable.i_trending_down, "reorder" to R.drawable.i_inventory, "hourly" to R.drawable.i_payments, "margin" to R.drawable.i_pie_chart, "break-even" to R.drawable.i_balance,
    "right-triangle" to R.drawable.i_change_history, "triangle" to R.drawable.i_change_history, "circle" to R.drawable.i_circle, "cylinder" to R.drawable.i_propane_tank, "box" to R.drawable.i_crop_square,
    "ppi" to R.drawable.i_monitor, "raid" to R.drawable.i_storage, "ups" to R.drawable.i_battery_charging_full, "ssd" to R.drawable.i_save, "video-storage" to R.drawable.i_videocam, "memory-speed" to R.drawable.i_speed, "pcie" to R.drawable.i_memory, "psu" to R.drawable.i_power_settings_new, "model-size" to R.drawable.i_smart_toy, "backup-space" to R.drawable.i_backup, "transfer" to R.drawable.i_download,
    "ohm" to R.drawable.i_bolt, "led" to R.drawable.i_lightbulb, "divider" to R.drawable.i_call_split, "parallel" to R.drawable.i_merge_type, "rc" to R.drawable.i_timer, "reactance" to R.drawable.i_waves, "resonance" to R.drawable.i_graphic_eq, "ac" to R.drawable.i_waves, "pwm" to R.drawable.i_tune, "timer-555" to R.drawable.i_timer, "base-resistor" to R.drawable.i_settings_suggest, "regulator" to R.drawable.i_device_thermostat,
    "opamp" to R.drawable.i_trending_up, "decibels" to R.drawable.i_volume_up, "transformer" to R.drawable.i_electrical_services, "voltage-drop" to R.drawable.i_cable, "awg" to R.drawable.i_cable, "battery-life" to R.drawable.i_battery_charging_full, "solar" to R.drawable.i_solar_power, "wavelength" to R.drawable.i_cell_tower,
    "gears" to R.drawable.i_settings, "belt" to R.drawable.i_sync_alt, "cutting-speed" to R.drawable.i_speed, "tap-drill" to R.drawable.i_hardware, "torque" to R.drawable.i_build, "motor-power" to R.drawable.i_bolt, "cylinder-force" to R.drawable.i_compress, "stress" to R.drawable.i_compress, "expansion" to R.drawable.i_device_thermostat, "stock-weight" to R.drawable.i_scale, "slope" to R.drawable.i_signal_cellular_alt, "wheel-speed" to R.drawable.i_speed)

private fun iconOf(t: Tool) = when (t) {
    Tool.CALCULATOR -> R.drawable.i_calculate; Tool.CONVERTER -> R.drawable.i_swap_horiz; Tool.GRAPH -> R.drawable.i_show_chart; Tool.OWN -> R.drawable.i_functions; Tool.TORCH -> R.drawable.i_flashlight_on; Tool.READER -> R.drawable.i_qr_code_scanner; Tool.MAKER -> R.drawable.i_qr_code
    Tool.NFC -> R.drawable.i_nfc; Tool.SNIPPETS -> R.drawable.i_content_paste; Tool.SKILLS -> R.drawable.i_school; Tool.SHOPPING -> R.drawable.i_shopping_cart; Tool.RECORDER -> R.drawable.i_mic; Tool.JOURNAL -> R.drawable.i_menu_book; Tool.HABITS -> R.drawable.i_event_repeat; Tool.WORK -> R.drawable.i_work; Tool.PAY -> R.drawable.i_payments
    Tool.TIMERS -> R.drawable.i_hourglass_top; Tool.STOPWATCH -> R.drawable.i_timer; Tool.INTERVALS -> R.drawable.i_fitness_center; Tool.COUNTDOWNS -> R.drawable.i_event; Tool.DATES -> R.drawable.i_today; Tool.CALENDAR -> R.drawable.i_calendar_month; Tool.CLOCKS -> R.drawable.i_public
    Tool.CODING -> R.drawable.i_code; Tool.TEXT -> R.drawable.i_text_fields; Tool.COMPARE -> R.drawable.i_compare_arrows; Tool.REGEX -> R.drawable.i_manage_search; Tool.JSON -> R.drawable.i_data_object; Tool.HASH -> R.drawable.i_verified; Tool.IDS -> R.drawable.i_fingerprint; Tool.UNIX -> R.drawable.i_schedule; Tool.CRON -> R.drawable.i_update; Tool.CONFIG -> R.drawable.i_settings_suggest; Tool.SQL -> R.drawable.i_table_chart; Tool.BASES -> R.drawable.i_tag
    Tool.SUBNET -> R.drawable.i_lan; Tool.CONNECTION -> R.drawable.i_wifi; Tool.REACH -> R.drawable.i_network_ping; Tool.LOOKUP -> R.drawable.i_dns; Tool.SITE -> R.drawable.i_language; Tool.REQUEST -> R.drawable.i_http; Tool.WAKE -> R.drawable.i_power_settings_new
    Tool.RESISTOR -> R.drawable.i_electrical_services; Tool.LOGIC -> R.drawable.i_schema; Tool.HOLES -> R.drawable.i_radio_button_checked; Tool.PC -> R.drawable.i_memory; Tool.HOSTS -> R.drawable.i_storage; Tool.FILES -> R.drawable.i_folder; Tool.PDF -> R.drawable.i_picture_as_pdf; Tool.MESH -> R.drawable.i_view_in_ar
    Tool.AI -> R.drawable.i_smart_toy; Tool.MEDIA -> R.drawable.i_play_circle; Tool.REMOTE -> R.drawable.i_settings_remote; Tool.BURNER -> R.drawable.i_travel_explore; Tool.SLEEP -> R.drawable.i_bedtime; Tool.CARD -> R.drawable.i_medical_services; Tool.SENSORS -> R.drawable.i_sensors; Tool.LEVEL -> R.drawable.i_explore; Tool.RULER -> R.drawable.i_straighten
}

/** The picture for a tool, calculator, article or guide, by its ID. */
@DrawableRes internal fun iconFor(id: String): Int = Tool.entries.firstOrNull { it.id == id }?.let(::iconOf) ?: fileTool(id)?.let(::iconOf) ?: CALC_ICONS[id.removePrefix("tool:")]
    ?: Knowledge.articleOf(id)?.let { packShelf(it.pack).icon } ?: Knowledge.guideOf(id)?.let { R.drawable.i_checklist } ?: R.drawable.i_functions

@Composable internal fun Picture(@DrawableRes icon: Int, modifier: Modifier = Modifier) = Icon(painterResource(icon), null, modifier.size(24.dp))

@Composable
private fun Framed(@DrawableRes icon: Int, strong: Boolean) = Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (strong) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer), Alignment.Center) {
    Icon(painterResource(icon), null, tint = if (strong) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary)
}

/** The header of a category. It stays at the top while its list is open, so it can be closed from anywhere in it. */
@Composable
internal fun ShelfRow(shelf: Shelf, count: Int, open: Boolean, toggle: () -> Unit) {
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "arrow")
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).clickable(onClickLabel = if (open) "Close" else "Open", onClick = toggle).semantics { heading(); stateDescription = if (open) "Open" else "Closed" }.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Framed(shelf.icon, true)
        Column(Modifier.weight(1f)) { Text(shelf.name, style = MaterialTheme.typography.titleMedium); if (shelf.about.isNotEmpty()) Quiet(shelf.about) }
        Quiet("$count", Modifier.semantics { contentDescription = "$count inside" })
        Icon(painterResource(R.drawable.i_expand_more), null, Modifier.rotate(turn))
    }
}

/** What an article has in it. */
internal enum class Mark(val label: String, @DrawableRes val icon: Int) { STEPS("Step by step", R.drawable.i_checklist), CALCULATOR("Calculator", R.drawable.i_calculate), TABLE("Table", R.drawable.i_table_chart), COMMANDS("Commands", R.drawable.i_terminal), YOURS("Your notes", R.drawable.i_edit_note) }

/** One thing in a list: picture, name, a line about it, and a star to keep it at hand. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThingRow(@DrawableRes icon: Int, title: String, about: String?, marks: List<Mark> = emptyList(), starred: Boolean? = null, star: () -> Unit = {}, open: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClick = open).padding(start = 16.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Framed(icon, false)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (!about.isNullOrEmpty()) Quiet(about)
                if (marks.isNotEmpty()) FlowRow(Modifier.padding(top = 4.dp), Arrangement.spacedBy(12.dp)) {
                    marks.forEach { Row(verticalAlignment = Alignment.CenterVertically) { Icon(painterResource(it.icon), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary); Text(it.label, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) } }
                }
            }
        }
        if (starred != null) IconButton(star) { Icon(painterResource(if (starred) R.drawable.i_star else R.drawable.i_star_border), if (starred) "Remove $title from favourites" else "Add $title to favourites", tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline) }
        else Spacer(Modifier.width(16.dp))
    }

internal class Tile(val name: String, @DrawableRes val icon: Int, val note: String? = null, val open: () -> Unit)

/** Big buttons side by side, for the things used most. */
@Composable
internal fun TileStrip(title: String, tiles: List<Tile>) { Heading(title); TileRow(tiles) }
@Composable
internal fun TileRow(tiles: List<Tile>) {
    val wide = (92 * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)).dp
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(tiles) { TileButton(it, Modifier.width(wide)) } }
}
@Composable
internal fun TileButton(t: Tile, modifier: Modifier) = Column(modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer).clickable(onClick = t.open).heightIn(min = 88.dp).padding(8.dp).semantics(mergeDescendants = true) { role = Role.Button },
    Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Icon(painterResource(t.icon), null, tint = MaterialTheme.colorScheme.primary)
    Text(t.name, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    t.note?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}
/** The same, laid out as a grid that fits the width and the size of the text. */
@Composable
internal fun TileGrid(tiles: List<Tile>) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val across = (maxWidth / (104 * LocalDensity.current.fontScale.coerceIn(1f, 1.8f)).dp).toInt().coerceIn(2, 6)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(across).forEach { row -> Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) { row.forEach { TileButton(it, Modifier.weight(1f).fillMaxHeight()) }; repeat(across - row.size) { Spacer(Modifier.weight(1f)) } } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.shelf(shelf: Shelf, count: Int, open: Boolean, toggle: () -> Unit, inside: LazyListScope.() -> Unit) {
    if (open) { stickyHeader(key = "shelf ${shelf.name}") { ShelfRow(shelf, count, true, toggle) }; inside(); item { HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) } }
    else item(key = "shelf ${shelf.name}") { ShelfRow(shelf, count, false, toggle) }
}
