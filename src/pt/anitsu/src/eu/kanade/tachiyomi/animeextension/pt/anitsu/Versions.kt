package eu.kanade.tachiyomi.animeextension.pt.anitsu

import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonString
import java.text.Normalizer

private val resolution = Regex("""(?i)(?<!\d)(360|480|540|576|720|900|1080|1440|2160)p\b""")
private val dimensions = Regex("""(?i)\b\d{3,4}x(\d{3,4})\b""")
private val bracketNumber = Regex("""(?<!\S)\[(\d{1,3}(?:[.,]\d+)?)\](?=\s|$|\[)""")
private val seasonFolder = Regex("""(?i)(?:s|t|season|temporada)[ .-]*\d{1,2}|\d{1,2}(?:st|nd|rd|th|ª|º|a)?\s*(?:season|temporada)""")
private val ordinalSeason = Regex("""(?i)^(\d{1,2})(?:st|nd|rd|th|ª|º|a)?\s*(?:season|temporada)[ .-]+(?=\d)""")
private val crossEpisode = Regex("""(?i)\b(\d{1,2})x(?=\d{1,4}\b)""")
private val separateFolder = Regex("""(?i)^\d+$|(?:^|\W)(?:arco|arc|cour|saga|vol(?:ume)?|parte|part|disco|disc|cap[ií]tulo)(?:\W|\d|$)""")
private val extra = Regex("""(?i)(?:^|[^\p{L}\d])(?:ova|oad|ona|specials?|especiais|especial|extras?|sp|ncop|nced|op|ed|trailer|filme|movie|parte|part|recap)(?:\d+)?(?:$|[^\p{L}\d])""")
private val versionFolder = Regex("""(?i)(?:fansub|vers[aã]o|version)[ _.-]+.+|\[[^\[\]/]+\]|(?:dual|multi)[ -]?audio|dublado|legendado|\d{3,4}p""")
private val spaces = Regex("""[\p{Zs}\t_]+""")
private val trailingTags = Regex("""(?:\s*\[[^\[\]]+]\.?)+$""")
private val releasePrefix = Regex("""^\[[^]]+]\s*""")

// Some releases omit the opening bracket of the audio tag, e.g. [1080p]FLAC].
private val missingAudioBracket = Regex("""(?i)(?<=\])(?=(?:flac|aac|opus)\])""")
private val releaseTag = Regex("""(?i)\s*[\[(](?:(?:bd|blu-?ray|web-dl|hdtv|dvd)(?:[ ._-]+\d{3,4}p)?|\d{3,4}p|[0-9a-f]{8}|(?:dual|multi)[ -]?audio|dublado|legendado|[xh]26[45]|hevc|avc|flac|aac|opus|\d{1,2}\s*bits?)[])]""")
private val openDimensions = Regex("""(\[\d{3,4}x\d{3,4})(?=\[)""")
private val releaseEnd = Regex("""(?i)(?<=\d)(?:\s+final)?\s*-$|(?<=\d)\s+(?:final|fim|end)$""")
private val tvMarker = Regex("""(?i)(?:^|\s+-\s+)TV$""")
private val indexedEpisode = Regex("""(?i)^(?:(.+?)[ _.-]+)??(?:[st](\d{1,2})[ ._-]*e|e(?:p(?:is[oó]dio|isode)?)?[ ._-]*)?(\d{1,4}(?:[.,]\d+)?)(?:v\d+)?(?:\s+[-–—]\s+(.+))?$""")

fun videoResolution(path: String) = resolution.findAll(path).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
    ?: dimensions.findAll(path).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()

private fun cleanRelease(value: String) = value.replace(missingAudioBracket, "[")
    .replaceFirst(releasePrefix, "")
    .replace(releaseTag, "")
    .trim()

private class Release(val key: String, val number: Float, val season: Int?, val subtitle: String, val series: String)

private fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFC).replace(spaces, " ").trim()

// Strip only a complete catalog title, so numbers in it cannot become episode numbers.
private fun withoutSeries(value: String, title: String): String {
    if (title.isBlank()) return value
    val candidate = if (value.startsWith(title, true)) value else value.replaceFirst(releasePrefix, "")
    if (!candidate.startsWith(title, true)) {
        if (!title.first().isDigit()) return value
        // A release can insert punctuation inside a numbered title, e.g. 86 - Eighty-Six - S01E01.
        val prefix = candidate.substringBeforeLast(" - ", "")
        if (prefix.isEmpty() || !prefix.filter(Char::isLetterOrDigit).equals(title.filter(Char::isLetterOrDigit), true)) return value
        return candidate.substringAfterLast(" - ")
    }
    val tail = candidate.drop(title.length)
    if (tail.isNotEmpty() && tail.first() !in " ._-([") return value
    return tail.trimStart(' ', '.', '_', '-')
}

private val datedFolder = Regex("""^\[(?:19|20)\d\d(?:\.\d+)?]\s+""")
private val interval = Regex("""(?:^|\s)(\d{1,4})\s*[-~]\s*(\d{1,4})(?=\s|$)(?!\s*~)""")
private val firstSeason = Regex("""(?i)\bseason 1 \+ ovas\b""")
private val editionSeason = Regex("""(?i)\bS0?1\b""")
private val editionMetadata = Regex("""(?i)\b(?:BD|DVD|HDTV|WEB-DL)\b|\d{3,4}p\b""")
private val yearTag = Regex("""\((?:19|20)\d\d\)""")
private val dottedVideo = Regex("""(?i)^(.*?\b(?:s\d{1,2}e|e)\d{1,4}|\d{3,4})\.(?:.*\.)?\d{3,4}p\..+$""")
private val leadingEpisode = Regex("""^(\d{2,4})\s+(?:\d+\s+)?\p{L}.*""")
private val remaster = Regex("""(?i)^\[[^]]+]\[(\d{1,4})](?:\[[^]]+])*\s*-\s*RMZ\b.*""")
private val technicalTail = Regex("""(?i)\s*(?:\(\d{3,4}x\d{3,4} [^()]+\)|- DVD \d{3,4}p)\.?$""")
private val revision = Regex("""(?i)[ .]v\d+$""")
private val pack = Regex("""(?i)^(?:ep?\s*)?\d{1,4}(?:-| )\d{1,4}(?:-\d{1,4})?$""")
private val subtitleSpace = Regex("""(?i)(?<=\d) -(?=\p{L})""")
private val numberedName = Regex("""^(.+\d+) - (\d{2,4})$""")

private fun identity(name: String) = name.filter(Char::isLetterOrDigit).lowercase()

// Dated folders identify a work inside a franchise. Keep that boundary even for identical numbers.
private fun editionKey(folders: List<String>, title: String, series: String, season: Int?, number: Float): String? {
    if (folders.isEmpty() || title.isBlank() || folders.any { separateFolder.containsMatchIn(it) }) return null
    val index = folders.indexOfLast { datedFolder.containsMatchIn(it) }
    val editions = folders.drop(index + 1)
    if (editions.isEmpty()) return null
    val batches = editions.mapIndexedNotNull { i, folder -> interval.find(folder)?.let { i to it } }
    for ((_, range) in batches) {
        val (start, end) = range.destructured
        if (number < start.toInt() || number > end.toInt()) return null
    }

    val name = identity(series).replace("prettycure", "precure")
    val base = identity(title)
    val suffix = "/${season ?: 1}/$number"
    if (index >= 0) {
        if (editions.none { '[' in it || editionMetadata.containsMatchIn(it) }) return null
        val work = folders[index].replaceFirst(datedFolder, "").substringBefore(" [")
        val expected = identity(work)
        val fullName = if (name.startsWith(base)) name else base + name
        val matches = name.isEmpty() || name == expected || fullName == expected ||
            (expected == base && name.endsWith(base)) ||
            (name == base + "2" && expected.startsWith(base)) ||
            (name.length >= 8 && expected.endsWith(name)) ||
            (fullName == identity(work.substringBeforeLast(" - ")))
        if (!matches) return null
        return "dated/" + folders.take(index + 1).joinToString("/") + suffix
    }
    if (name.isNotEmpty() && name != base) return null
    batches.firstOrNull()?.let { (i, range) ->
        val folder = editions[i]
        if ('[' in folder && identity(folder.take(range.range.first)) == base) {
            return "batch/" + editions.take(i).joinToString("/") + "/$base" + suffix
        }
    }
    val root = identity(editions.first())
    // Numbers inside the catalog title are neither a release range nor a season tag.
    val edition = withoutSeries(editions.first(), title)
    if (!root.contains(base) || '[' !in editions.first()) return null
    if (editions.size > 1 && batches.isEmpty() && !identity(editions[1]).startsWith("1$base")) return null
    if (batches.none { it.first > 0 } && !firstSeason.containsMatchIn(edition) &&
        !editionSeason.containsMatchIn(edition) && !editions.first().startsWith("$title [DVD", true)
    ) {
        return null
    }
    return "main/$base$suffix"
}

private fun release(path: String, title: String): Release? {
    val catalogTitle = normalized(title)
    val raw = path.substringBeforeLast('.').split('/').map(::normalized)
    val directories = raw.dropLast(1)
    val parts = directories.map { if (datedFolder.containsMatchIn(it)) it else withoutSeries(it, catalogTitle) } +
        withoutSeries(raw.last(), catalogTitle)
    val stem = parts.last().replace(bracketNumber) { it.groupValues[1] }
    val cleaned = cleanRelease(stem.replace(subtitleSpace, " - ").replace(openDimensions, "$1]").replace(revision, ""))
        .replace(trailingTags, "").trim().replace(technicalTail, "").trim()
        .replace(revision, "").replace(releaseEnd, "")
        .replace(ordinalSeason) { "S" + it.groupValues[1] + "E" }
        .replace(crossEpisode) { "S" + it.groupValues[1] + "E" }
    val dated = directories.any { datedFolder.containsMatchIn(it) }
    val batch = directories.any { interval.containsMatchIn(it) }
    val web = dottedVideo.matchEntire(cleaned)?.groupValues?.get(1)
    val numbered = leadingEpisode.matchEntire(cleaned)?.takeIf { batch }?.groupValues?.get(1)
    val filename = remaster.matchEntire(raw.last())?.groupValues?.get(1)
        ?: web ?: numbered
        ?: numberedName.matchEntire(cleaned)?.takeIf { dated }?.let { it.groupValues[1] + " " + it.groupValues[2] }
        ?: cleaned
    if (pack.containsMatchIn(filename)) return null
    val match = indexedEpisode.matchEntire(filename) ?: return null
    val (prefix, seasonText, rawNumber, subtitle) = match.destructured
    val series = prefix.replace(yearTag, "").trim().takeUnless { it.replace(tvMarker, "").filter(Char::isLetterOrDigit).equals(catalogTitle.filter(Char::isLetterOrDigit), true) }.orEmpty()
    val number = rawNumber.replace(',', '.').toFloatOrNull() ?: return null
    if (number >= 1900 || parts.dropLast(1).any { extra.containsMatchIn(it) }) return null
    if (extra.containsMatchIn(web ?: numbered ?: parts.last())) return null
    val folderSeasons = parts.dropLast(1).filter(seasonFolder::matches).map { it.filter(Char::isDigit).toInt() }
    val seasons = (folderSeasons + listOfNotNull(seasonText.toIntOrNull())).distinct()
    if (seasons.size > 1) return null
    val season = seasons.firstOrNull() ?: seasonNumber(parts.joinToString("/"))
    // Some WEB releases use absolute numbering across season subfolders.
    val absolute = web != null && web.all(Char::isDigit) && directories.size > 1 &&
        editionMetadata.containsMatchIn(directories.last()) && editionMetadata.containsMatchIn(directories[directories.lastIndex - 1])
    val scoped = editionKey(directories, catalogTitle, series, if (absolute) null else season, number)
    if (scoped != null) return Release(scoped, number, season, subtitle, series.lowercase())
    val folders = parts.dropLast(1).filterNot {
        seasonFolder.matches(it) || cleanRelease(it).isBlank() || versionFolder.matches(it) || (releasePrefix.containsMatchIn(it) && cleanRelease(it).equals(series, true))
    }
    val key = (folders + listOf(series, season.toString(), number.toString())).joinToString("/").lowercase()
    return Release(key, number, season, subtitle, series.lowercase())
}

// Only compare sibling editions with identical, unambiguous episode sequences.
private fun parallelEditions(releases: Map<String, Release?>): Map<String, String> {
    val folders = releases.keys.groupBy { it.substringBeforeLast('/', "") }
    val sequences = mutableMapOf<String, MutableList<String>>()
    for ((folder, paths) in folders) {
        // Season is part of the signature even when only one edition has a season folder.
        val levels = folder.split('/').map(::normalized).filterNot(seasonFolder::matches)
        val name = levels.lastOrNull() ?: continue
        if (name.isBlank() || datedFolder.containsMatchIn(name) || separateFolder.containsMatchIn(name)) continue
        val items = paths.mapNotNull { releases[it] }
        if (items.size != paths.size || items.size < 3) continue
        val series = items.map { it.series }.distinct().singleOrNull() ?: continue
        val season = items.map { it.season ?: 0 }.distinct().singleOrNull() ?: continue
        val numbers = items.map { it.number }.toSortedSet()
        if (numbers.size != paths.size) continue
        val parent = levels.dropLast(1).joinToString("/")
        val signature = listOf(parent, series, season, numbers).joinToString("/")
        sequences.getOrPut(signature) { mutableListOf() }.add(folder)
    }
    val aliases = mutableMapOf<String, String>()
    for (siblings in sequences.values) {
        if (siblings.size < 2) continue
        val reference = siblings.firstOrNull { versionFolder.matches(it.substringAfterLast('/')) } ?: siblings.first()
        val keys = folders.getValue(reference).mapNotNull { releases[it] }.associate { it.number to it.key }
        for (folder in siblings) {
            for (path in folders.getValue(folder)) {
                val item = releases[path] ?: continue
                aliases[path] = keys.getValue(item.number)
            }
        }
    }
    return aliases
}

fun groupVersions(paths: List<String>, enabled: Boolean, title: String = ""): List<List<String>> {
    if (!enabled) return paths.map { listOf(it) }
    val releases = paths.associateWith { release(it, title) }
    val parallel = parallelEditions(releases)
    return paths.groupBy { parallel[it] ?: releases[it]?.key ?: "file:$it" }.values.flatMap { files ->
        // One edition can omit the subtitle. Conflicting titles are ambiguous.
        val titles = files.mapNotNull { releases[it]?.subtitle?.lowercase() }.filter { it.isNotBlank() }.distinct()
        val ambiguous = files.groupBy { it.substringBeforeLast('/', "") }.values.any { siblings ->
            siblings.size > 1 && siblings.any {
                val filename = it.substringAfterLast('/')
                !releasePrefix.containsMatchIn(filename) && !releaseTag.containsMatchIn(filename)
            }
        }
        if (titles.size > 1 || ambiguous) files.map { listOf(it) } else listOf(files.sorted())
    }
}

private val bundledEpisodes = Regex("""(?i)(?:^|\s)(?:ep?\s*)?(\d{1,4})[- ](\d{1,4})(?:-(\d{1,4}))?$""")
private val liveFolder = Regex("""(?i)\blive[ ._-]?action\b""")
private val releaseDate = Regex("""^\d{4}\.\d{2}\.\d{2} - (.+)$""")
private val movieTitle = Regex("""(?i)^(?:movie|filme) (\d+) - (.+)$""")
private val specialTitle = Regex("""(?i)^(?:special|especial) - (.+)$""")
private val releaseYear = Regex("""[ .](?:19|20)\d{2}(?:\.|$)""")

fun groupNumber(files: List<String>, title: String = "") = release(files.first(), title)?.number
    ?: episodeNumber(files.first().substringBeforeLast('.'))?.takeIf { it < 1900 }

private fun singleEdition(path: String): String {
    val file = path.substringAfterLast('/')
    val tag = bracket.find(file)?.takeIf { it.range.first == 0 }?.groupValues?.get(1)
    val label = when {
        tag != null && !checksum.matches(tag) && !tag.all(Char::isDigit) -> tag
        file.contains("WEB-DL", true) -> "WEB-DL"
        else -> videoResolution(path)?.let { "${it}p" }
    }
    return label?.let { " · $it" }.orEmpty()
}

private fun unnumberedTitle(path: String, title: String): String {
    val folders = path.split('/').dropLast(1)
    val file = normalized(path.substringAfterLast('/').substringBeforeLast('.'))
    val clean = cleanRelease(file).replace(trailingTags, "").trim().replace(technicalTail, "").trim()
    val edition = singleEdition(path)
    if (folders.any { liveFolder.containsMatchIn(it) }) {
        val film = folders.asReversed().firstNotNullOfOrNull { releaseDate.matchEntire(it)?.groupValues?.get(1) }
            ?: clean.split(releaseYear, limit = 2).first().replace('.', ' ')
        return "Live action · $film"
    }
    val work = folders.lastOrNull { datedFolder.containsMatchIn(it) }
        ?.replaceFirst(datedFolder, "")?.removePrefix("$title ")
    if (work != null) {
        movieTitle.matchEntire(work)?.let {
            val (number, name) = it.destructured
            return "Filme $number · $name$edition"
        }
        specialTitle.matchEntire(work)?.let { return "Especial · ${it.groupValues[1]}$edition" }
    }
    bundledEpisodes.find(clean)?.let {
        val (start, middle, last) = it.destructured
        val end = last.ifEmpty { middle }
        if (end.toInt() - start.toInt() in 1..2 && end.toInt() < 1900) {
            return "Episódios $start–$end$edition"
        }
    }
    return clean.ifBlank { file } + edition
}

fun groupTitle(files: List<String>, title: String = ""): String {
    val versions = files.mapNotNull { release(it, title) }
    val first = versions.firstOrNull() ?: return unnumberedTitle(files.first(), title)
    val label = first.number.toString().removeSuffix(".0").padStart(2, '0')
    val season = first.season?.let { "T$it · " }.orEmpty()
    val subtitle = versions.firstOrNull { it.subtitle.isNotBlank() }?.let { " · ${it.subtitle}" }.orEmpty()
    val work = files.first().split('/').dropLast(1).lastOrNull { datedFolder.containsMatchIn(it) }
        ?.replaceFirst(datedFolder, "")?.substringBefore(" [")
        ?.takeUnless { it.equals(title, true) }?.removePrefix("$title - ")
    val context = work?.let { " · $it" }.orEmpty()
    val edition = if (files.size == 1) singleEdition(files.first()) else " · ${files.size} versões"
    return "${season}Episódio $label$edition$context$subtitle"
}

fun orderedVersions(paths: List<String>, quality: String?): List<String> {
    val target = quality?.toIntOrNull()
    return paths.sortedWith(
        compareByDescending<String> { target != null && videoResolution(it) == target }
            .thenByDescending { videoResolution(it) ?: 0 },
    )
}

private const val GROUP = "anitsu:versions:"

fun episodePath(root: String, files: List<String>): String {
    if (files.size == 1) return "$root/${files.single()}"
    return GROUP + files.sorted().map { "$root/$it" }.toJsonString()
}

fun videoPaths(url: String): List<String> = if (url.startsWith(GROUP)) url.removePrefix(GROUP).parseAs<List<String>>() else listOf(url)

private val bracket = Regex("""\[([^]]+)]""")
private val checksum = Regex("""(?i)[a-f0-9]{8}""")

fun versionLabels(paths: List<String>): List<String> {
    val prefix = paths.reduce { prefix, path -> prefix.commonPrefixWith(path) }.substringBeforeLast('/', "")
    val relative = paths.map { it.removePrefix("$prefix/") }
    val labels = relative.map { path ->
        val folder = path.substringBeforeLast('/', "").substringAfterLast('/')
        val tags = bracket.findAll(path.replace(missingAudioBracket, "[")).map { it.groupValues[1] }.filterNot { checksum.matches(it) }
        val label = listOf(folder).filter { it.isNotBlank() && '[' !in it } + tags.toList()
        label.distinct().joinToString(" · ").ifEmpty { path }
    }
    return if (labels.distinct().size == paths.size) labels else relative
}
