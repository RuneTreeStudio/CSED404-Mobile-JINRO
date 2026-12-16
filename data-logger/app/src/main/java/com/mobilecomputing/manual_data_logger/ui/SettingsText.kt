package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.cloud.CloudSync
import com.mobilecomputing.manual_data_logger.data.cloud.EstimationJob
import com.mobilecomputing.manual_data_logger.data.cloud.LastSync
import com.mobilecomputing.manual_data_logger.data.cloud.Latest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/** What the popup says at the end of an action. */
data class Report(val title: String, val text: String)

/** Whether the downloaded cycles are the last ones of the cloud. */
sealed interface Freshness {
    data object Checking : Freshness
    data object Unknown : Freshness
    data class Known(val latest: Latest, val downloadedAt: Long?) : Freshness {
        val upToDate: Boolean get() = latest.computedAt == downloadedAt
    }
}

/** Nothing to download is the only reason to refuse: without an answer of the cloud, trying is harmless. */
val Freshness.canDownload: Boolean get() = !(this is Freshness.Known && upToDate)

fun Freshness.downloadLabel(): String = when {
    this is Freshness.Known && latest.computedAt == null -> "Le cloud n'a encore calculé aucun cycle"
    this is Freshness.Known && upToDate -> "Vous avez déjà la dernière version"
    this is Freshness.Known -> "Une nouvelle version est disponible"
    else -> "Récupérer les cycles actuels depuis le cloud"
}

fun Freshness.checkLabel(): String = when (this) {
    Freshness.Checking -> "Vérification…"
    Freshness.Unknown -> "Impossible de joindre le cloud"
    is Freshness.Known -> "Dernier calcul du cloud : " + (latest.computedAt?.let(::formatDateTime) ?: "aucun")
}

fun downloadReport(result: Result<Int>, tookMs: Long): Report = result.fold(
    { Report("Cycles synchronisés", "${count(it, "cycle reçu", "cycles reçus")} en ${duration(tookMs)}.") },
    { Report("Échec de la synchronisation", offline(it.message) + " Les cycles déjà présents sont conservés.") }
)

fun sendReport(result: CloudSync.Result, tookMs: Long): Report = when (result) {
    is CloudSync.Result.Ok -> {
        val refused = if (result.rejected > 0) " ${count(result.rejected, "refusé", "refusés")} par le serveur." else ""
        if (result.sent == 0 && result.rejected == 0) Report("Rien à envoyer", "Tous vos logs sont déjà dans le cloud.")
        else Report("Logs envoyés", "${count(result.sent, "log envoyé", "logs envoyés")} en ${duration(tookMs)}.$refused")
    }
    is CloudSync.Result.ClockSkew -> Report(
        "Envoi refusé",
        "L'horloge du téléphone est décalée de ${abs(result.skewMs) / 1000} s. " +
            "Activez l'heure automatique dans les réglages du téléphone."
    )
    is CloudSync.Result.Offline -> Report("Échec de l'envoi", offline(result.reason))
    is CloudSync.Result.Busy -> Report("Envoi déjà en cours", "Réessayez dans un instant.")
}

fun estimationReport(result: EstimationJob.Result): Report = when (result) {
    is EstimationJob.Result.Done -> {
        val run = result.run
        val took = duration((run.finishedAt ?: run.startedAt) - run.startedAt)
        when {
            run.failed -> Report("Échec du calcul", "L'algorithme s'est arrêté sur une erreur.")
            run.changed -> Report("Calcul terminé", "${count(run.lights, "cycle estimé", "cycles estimés")} en $took.")
            else -> Report("Rien de nouveau", "Tous les logs du cloud étaient déjà inclus. Vérifié en $took.")
        }
    }
    is EstimationJob.Result.TooSoon ->
        Report("Calcul trop récent", "Réessayez dans ${ceil(result.retryAfterMs / 1000.0).toInt()} s.")
    is EstimationJob.Result.Offline -> Report("Échec du lancement", offline(result.reason))
    is EstimationJob.Result.NoAnswer ->
        Report("Pas de réponse", "Le calcul est lancé, mais sa fin n'a pas pu être vérifiée.")
}

fun checkReport(freshness: Freshness, tookMs: Long): Report = when {
    freshness !is Freshness.Known -> Report("Échec de la vérification", offline(null))
    else -> Report(
        if (freshness.upToDate) "Vous êtes à jour" else "Nouvelle version disponible",
        freshness.checkLabel() + " (${count(freshness.latest.lights, "cycle", "cycles")}). Vérifié en ${duration(tookMs)}."
    )
}

fun lastSyncText(last: LastSync?): String {
    if (last == null) return "Dernier envoi : aucun pour l'instant"
    val at = formatDateTime(last.atMs)
    return when (last.kind) {
        LastSync.Kind.OK -> "Dernier envoi : $at (${count(last.value.toInt(), "log", "logs")})"
        LastSync.Kind.CLOCK_SKEW ->
            "Dernier essai : $at, refusé car l'horloge du téléphone est décalée de ${abs(last.value) / 1000} s"
        LastSync.Kind.OFFLINE -> "Dernier essai : $at, échec (réseau ou serveur)"
    }
}

private fun offline(reason: String?) =
    "Pas de connexion ou serveur injoignable" + (reason?.let { " ($it)" } ?: "") + "."

/** In French, zero is singular. */
private fun count(n: Int, one: String, many: String) = "$n ${if (n < 2) one else many}"

private fun duration(ms: Long) = String.format(Locale.FRANCE, "%.1f s", ms / 1000.0)
