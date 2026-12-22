package com.cineflow.app.data.repository

import android.content.Context
import com.cineflow.app.data.model.GroupedWork
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Résolution d'alias bilingues (EN <-> FR <-> Romaji) sans consommation de bande passante :
 * - Dictionnaire statique embarqué des animés les plus recherchés en anglais
 * - Apprentissage local persistant des alias résolus via TMDB/AniList (0 octet aux recherches suivantes)
 */
object SearchAliasResolver {
    private const val PREFS_NAME = "animstream_search_aliases"
    private const val ENTRY_SEP = "\u001F"

    private val memAliasesByWorkId = ConcurrentHashMap<String, Set<String>>()
    @Volatile
    private var prefsLoaded = false

    // Paires (titre anglais / variantes -> équivalents FR / Romaji présents dans le catalogue)
    private val BUILTIN_ALIAS_GROUPS: List<List<String>> = listOf(
        listOf("attack on titan", "l attaque des titans", "shingeki no kyojin", "aot"),
        listOf("demon slayer", "kimetsu no yaiba"),
        listOf("that time i got reincarnated as a slime", "moi quand je me reincarne en slime", "tensei shitara slime datta ken", "tensura"),
        listOf("my hero academia", "boku no hero academia", "mha"),
        listOf("the apothecary diaries", "les carnets de l apothicaire", "kusuriya no hitorigoto"),
        listOf("frieren beyond journey s end", "frieren", "sousou no frieren"),
        listOf("solo leveling", "ore dake level up na ken"),
        listOf("the eminence in shadow", "kage no jitsuryokusha ni naritakute"),
        listOf("fullmetal alchemist brotherhood", "fullmetal alchemist", "hagane no renkinjutsushi", "fmab"),
        listOf("delicious in dungeon", "gloutons et dragons", "dungeon meshi"),
        listOf("kaguya sama love is war", "kaguya sama", "love is war"),
        listOf("case closed", "detective conan"),
        listOf("kuroko s basketball", "kuroko no basket"),
        listOf("spirited away", "le voyage de chihiro", "sen to chihiro"),
        listOf("your name", "kimi no na wa"),
        listOf("a silent voice", "koe no katachi"),
        listOf("grave of the fireflies", "le tombeau des lucioles"),
        listOf("princess mononoke", "princesse mononoke", "mononoke hime"),
        listOf("howl s moving castle", "le chateau ambulant"),
        listOf("my neighbor totoro", "mon voisin totoro"),
        listOf("weathering with you", "les enfants du temps", "tenki no ko"),
        listOf("suzume", "suzume no tojimari"),
        listOf("the boy and the heron", "le garcon et le heron"),
        listOf("the seven deadly sins", "seven deadly sins", "nanatsu no taizai"),
        listOf("the promised neverland", "promised neverland", "yakusoku no neverland"),
        listOf("assassination classroom", "ansatsu kyoushitsu"),
        listOf("the rising of the shield hero", "rising of the shield hero", "shield hero", "tate no yuusha"),
        listOf("mushoku tensei jobless reincarnation", "jobless reincarnation", "mushoku tensei"),
        listOf("konosuba god s blessing on this wonderful world", "konosuba"),
        listOf("re zero starting life in another world", "re zero", "rezero"),
        listOf("is it wrong to try to pick up girls in a dungeon", "danmachi", "familia myth"),
        listOf("rascal does not dream of bunny girl senpai", "bunny girl senpai", "seishun buta yarou"),
        listOf("the quintessential quintuplets", "gotoubun no hanayome"),
        listOf("fruits basket", "furuba"),
        listOf("your lie in april", "shigatsu wa kimi no uso"),
        listOf("anohana the flower we saw that day", "anohana"),
        listOf("erased", "boku dake ga inai machi"),
        listOf("parasyte the maxim", "parasyte", "parasite", "kiseijuu"),
        listOf("rurouni kenshin", "kenshin le vagabond"),
        listOf("fist of the north star", "ken le survivant", "hokuto no ken"),
        listOf("saint seiya", "les chevaliers du zodiaque", "knights of the zodiac"),
        listOf("captain tsubasa", "olive et tom"),
        listOf("city hunter", "nicky larson"),
        listOf("seraph of the end", "owari no seraph"),
        listOf("blue exorcist", "ao no exorcist"),
        listOf("classroom of the elite", "youkoso jitsuryoku"),
        listOf("the irregular at magic high school", "mahouka koukou no rettousei"),
        listOf("jojo s bizarre adventure", "jojo"),
        listOf("jujutsu kaisen", "jjk"),
        listOf("one punch man", "opm"),
        listOf("attack on titan the final season", "l attaque des titans"),
        listOf("record of ragnarok", "shuumatsu no walkure"),
        listOf("mob psycho 100", "mob psycho"),
        listOf("code geass lelouch of the rebellion", "code geass"),
        listOf("neon genesis evangelion", "evangelion"),
        listOf("tokyo ghoul", "tokyo ghoul re"),
        listOf("hunter x hunter", "hunter hunter", "hxh"),
        listOf("my dress up darling", "sono bisque doll", "sexy cosplay doll"),
        listOf("miss kobayashi s dragon maid", "kobayashi san chi no maid dragon"),
        listOf("the tunnel to summer the exit of goodbyes", "the tunnel to summer"),
        listOf("i want to eat your pancreas", "je veux manger ton pancreas", "kimi no suizou wo tabetai"),
        listOf("march comes in like a lion", "3 gatsu no lion"),
        listOf("land of the lustrous", "houseki no kuni"),
        listOf("made in abyss", "made in abyss"),
        listOf("bocchi the rock", "bocchi the rock"),
        listOf("o maiden in your savage season", "araburu kisetsu"),
        listOf("my teen romantic comedy snafu", "oregairu", "yahari ore no seishun"),
        listOf("the disastrous life of saiki k", "saiki kusuo", "saiki k"),
        listOf("love chunibyo other delusions", "chuunibyou demo koi ga shitai"),
        listOf("the devil is a part timer", "hataraku maou sama"),
        listOf("heavenly delusion", "tengoku daimakyou"),
        listOf("pluto", "pluto"),
        listOf("chiikawa", "chiikawa"),
        listOf("kaiju no 8", "kaiju 8"),
        listOf("shangri la frontier", "shangri la frontier"),
        listOf("mashle magic and muscles", "mashle"),
        listOf("dandadan", "dan da dan"),
        listOf("tower of god", "kami no tou"),
        listOf("god of high school", "the god of high school"),
        listOf("no game no life", "ngnl"),
        listOf("sword art online", "sao"),
        listOf("log horizon", "log horizon"),
        listOf("fairy tail", "fairy tail"),
        listOf("black clover", "black clover"),
        listOf("dragon ball z", "dbz"),
        listOf("dragon ball super", "dbs"),
        listOf("one piece", "one piece"),
        listOf("bleach thousand year blood war", "bleach"),
        listOf("diamond no ace", "ace of diamond", "daiya no a")
    )

    fun normalizeKey(raw: String): String {
        val normalizedQuotes = CatalogNormalization.normalizeTypography(raw).lowercase()
        val decomposed = Normalizer.normalize(normalizedQuotes, Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("[\\p{InCombiningDiacriticalMarks}]"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun ensureLoaded(context: Context) {
        if (prefsLoaded) return
        synchronized(this) {
            if (prefsLoaded) return
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.all.forEach { (workId, rawVal) ->
                    val rawStr = rawVal as? String ?: return@forEach
                    val set = rawStr.split(ENTRY_SEP).map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                    if (set.isNotEmpty()) {
                        memAliasesByWorkId[workId] = set
                    }
                }
            }
            prefsLoaded = true
        }
    }

    fun getLearnedAliases(context: Context, workId: String): Set<String> {
        ensureLoaded(context)
        return memAliasesByWorkId[workId].orEmpty()
    }

    fun recordLearnedAlias(context: Context, workId: String, alias: String) {
        recordLearnedAliases(context, workId, listOf(alias))
    }

    fun recordLearnedAliases(context: Context, workId: String, aliases: Collection<String>) {
        if (workId.isBlank() || aliases.isEmpty()) return
        ensureLoaded(context)

        val current = memAliasesByWorkId[workId].orEmpty().toMutableList()
        val existingNorms = current.mapTo(HashSet()) { normalizeKey(it) }
        var changed = false

        for (raw in aliases) {
            val clean = raw.trim()
            if (clean.length < 2) continue
            val norm = normalizeKey(clean)
            if (norm.isBlank() || existingNorms.contains(norm)) continue
            current.add(clean)
            existingNorms.add(norm)
            changed = true
        }

        if (!changed) return
        val updated = current.takeLast(20).toSet()
        memAliasesByWorkId[workId] = updated
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(workId, updated.joinToString(ENTRY_SEP))
                .apply()
        }
    }

    /**
     * Étend une requête anglaise vers ses équivalents FR/Romaji connus localement (0 octet réseau).
     */
    fun expandQueryLocally(rawQuery: String): List<String> {
        val normQuery = normalizeKey(rawQuery)
        if (normQuery.length < 2) return listOf(normQuery).filter { it.isNotEmpty() }

        val expanded = LinkedHashSet<String>()
        expanded.add(normQuery)

        for (group in BUILTIN_ALIAS_GROUPS) {
            val matched = group.any { alias ->
                alias == normQuery ||
                    (normQuery.length >= 4 && (alias.contains(normQuery) || normQuery.contains(alias)))
            }
            if (matched) {
                expanded.addAll(group)
            }
        }
        return expanded.toList()
    }

    fun getBuiltinEquivalents(title: String): List<String> {
        val norm = normalizeKey(title)
        if (norm.length < 3) return emptyList()
        for (group in BUILTIN_ALIAS_GROUPS) {
            if (group.any { it == norm }) {
                return group
            }
        }
        return emptyList()
    }

    fun areBuiltinEquivalent(a: String, b: String): Boolean {
        val normA = normalizeKey(a)
        val normB = normalizeKey(b)
        if (normA.isBlank() || normB.isBlank()) return false
        if (normA == normB) return true
        return BUILTIN_ALIAS_GROUPS.any { group ->
            group.contains(normA) && group.contains(normB)
        }
    }

    fun searchLocalWorksWithAliases(
        context: Context,
        works: List<GroupedWork>,
        rawQuery: String
    ): List<GroupedWork> {
        val cleanRaw = rawQuery.trim().lowercase()
        val normRaw = normalizeKey(rawQuery)
        if (cleanRaw.isEmpty() || normRaw.isEmpty()) return works

        ensureLoaded(context)
        val queryVariants = expandQueryLocally(rawQuery)

        fun scoreText(candidateRaw: String, baseWeight: Int): Int {
            if (candidateRaw.isBlank()) return 0
            val normCand = normalizeKey(candidateRaw)
            if (normCand.isEmpty()) return 0

            var best = 0
            for (qv in queryVariants) {
                val factor = if (qv == normRaw) 1.0 else 0.92
                val rawScore = when {
                    normCand == qv -> 100
                    normCand.startsWith(qv) -> 85
                    normCand.split(' ').any { it.startsWith(qv) } -> 65
                    normCand.contains(qv) -> 45
                    else -> 0
                }
                val weighted = (rawScore * factor * (baseWeight / 100.0)).toInt()
                if (weighted > best) best = weighted
            }
            return best
        }

        return works
            .mapNotNull { work ->
                var best = maxOf(
                    scoreText(work.titreSerie, 100),
                    scoreText(work.originalTitle.orEmpty(), 96)
                )
                for (inlineAlias in work.aliases) {
                    val s = scoreText(inlineAlias, 95)
                    if (s > best) best = s
                }
                val learned = memAliasesByWorkId[work.id].orEmpty()
                for (alias in learned) {
                    val s = scoreText(alias, 95)
                    if (s > best) best = s
                }
                if (best == 0 && work.genres.any { normalizeKey(it).contains(normRaw) }) {
                    best = 20
                }
                if (best == 0 && work.synopsis.isNotBlank() && normalizeKey(work.synopsis).contains(normRaw)) {
                    best = 10
                }
                if (best > 0) work to best else null
            }
            .sortedWith(
                compareByDescending<Pair<GroupedWork, Int>> { it.second }
                    .thenBy { it.first.titreSerie.length }
                    .thenByDescending { it.first.rating }
            )
            .map { it.first }
    }
}
