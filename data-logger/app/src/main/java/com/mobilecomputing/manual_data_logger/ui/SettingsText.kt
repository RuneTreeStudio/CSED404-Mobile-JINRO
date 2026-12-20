package com.mobilecomputing.manual_data_logger.ui

import com.mobilecomputing.manual_data_logger.data.cloud.CloudSync
import com.mobilecomputing.manual_data_logger.data.cloud.EstimationJob
import com.mobilecomputing.manual_data_logger.data.cloud.LastSync
import com.mobilecomputing.manual_data_logger.data.cloud.Latest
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
    this is Freshness.Known && latest.computedAt == null ->
        tr("The cloud has not computed any cycle yet", "Le cloud n'a encore calculé aucun cycle")
    this is Freshness.Known && upToDate -> tr("You already have the latest version", "Vous avez déjà la dernière version")
    this is Freshness.Known -> tr("A new version is available", "Une nouvelle version est disponible")
    else -> tr("Get the current cycles from the cloud", "Récupérer les cycles actuels depuis le cloud")
}

fun Freshness.checkLabel(): String = when (this) {
    Freshness.Checking -> tr("Checking…", "Vérification…")
    Freshness.Unknown -> tr("Cannot reach the cloud", "Impossible de joindre le cloud")
    is Freshness.Known -> tr("Last cloud computation: ", "Dernier calcul du cloud : ") +
        (latest.computedAt?.let(::formatDateTime) ?: tr("none", "aucun"))
}

fun downloadReport(result: Result<Int>, tookMs: Long): Report = result.fold(
    {
        Report(
            tr("Cycles synced", "Cycles synchronisés"),
            "${count(it, tr("cycle received", "cycle reçu"), tr("cycles received", "cycles reçus"))} " +
                tr("in", "en") + " ${duration(tookMs)}."
        )
    },
    {
        Report(
            tr("Sync failed", "Échec de la synchronisation"),
            offline(it.message) + tr(
                " The cycles already on the phone are kept.",
                " Les cycles déjà présents sont conservés."
            )
        )
    }
)

fun sendReport(result: CloudSync.Result, tookMs: Long): Report = when (result) {
    is CloudSync.Result.Ok -> {
        val refused = if (result.rejected == 0) "" else
            " ${count(result.rejected, tr("rejected", "refusé"), tr("rejected", "refusés"))} " +
                tr("by the server.", "par le serveur.")
        if (result.sent == 0 && result.rejected == 0) {
            Report(
                tr("Nothing to send", "Rien à envoyer"),
                tr("All your logs are already in the cloud.", "Tous vos logs sont déjà dans le cloud.")
            )
        } else {
            Report(
                tr("Logs sent", "Logs envoyés"),
                "${count(result.sent, tr("log sent", "log envoyé"), tr("logs sent", "logs envoyés"))} " +
                    tr("in", "en") + " ${duration(tookMs)}.$refused"
            )
        }
    }
    is CloudSync.Result.ClockSkew -> Report(
        tr("Upload refused", "Envoi refusé"),
        tr(
            "The phone's clock is off by ${abs(result.skewMs) / 1000} s. Turn on automatic time in the phone's settings.",
            "L'horloge du téléphone est décalée de ${abs(result.skewMs) / 1000} s. " +
                "Activez l'heure automatique dans les réglages du téléphone."
        )
    )
    is CloudSync.Result.Offline -> Report(tr("Upload failed", "Échec de l'envoi"), offline(result.reason))
    is CloudSync.Result.Busy ->
        Report(tr("Upload already in progress", "Envoi déjà en cours"), tr("Try again in a moment.", "Réessayez dans un instant."))
}

fun estimationReport(result: EstimationJob.Result): Report = when (result) {
    is EstimationJob.Result.Done -> {
        val run = result.run
        val took = duration((run.finishedAt ?: run.startedAt) - run.startedAt)
        when {
            run.failed -> Report(
                tr("Computation failed", "Échec du calcul"),
                tr("The algorithm stopped on an error.", "L'algorithme s'est arrêté sur une erreur.")
            )
            run.changed -> Report(
                tr("Computation done", "Calcul terminé"),
                "${count(run.lights, tr("cycle estimated", "cycle estimé"), tr("cycles estimated", "cycles estimés"))} " +
                    tr("in", "en") + " $took."
            )
            else -> Report(
                tr("Nothing new", "Rien de nouveau"),
                tr(
                    "All the logs in the cloud were already included. Checked in $took.",
                    "Tous les logs du cloud étaient déjà inclus. Vérifié en $took."
                )
            )
        }
    }
    is EstimationJob.Result.TooSoon -> {
        val seconds = ceil(result.retryAfterMs / 1000.0).toInt()
        Report(
            tr("Computed too recently", "Calcul trop récent"),
            tr("Try again in $seconds s.", "Réessayez dans $seconds s.")
        )
    }
    is EstimationJob.Result.Offline -> Report(tr("Launch failed", "Échec du lancement"), offline(result.reason))
    is EstimationJob.Result.NoAnswer -> Report(
        tr("No answer", "Pas de réponse"),
        tr(
            "The computation was started, but its end could not be checked.",
            "Le calcul est lancé, mais sa fin n'a pas pu être vérifiée."
        )
    )
}

fun checkReport(freshness: Freshness, tookMs: Long): Report = when {
    freshness !is Freshness.Known -> Report(tr("Check failed", "Échec de la vérification"), offline(null))
    else -> Report(
        if (freshness.upToDate) tr("You are up to date", "Vous êtes à jour")
        else tr("New version available", "Nouvelle version disponible"),
        freshness.checkLabel() + " (${count(freshness.latest.lights, "cycle", "cycles")}). " +
            tr("Checked in", "Vérifié en") + " ${duration(tookMs)}."
    )
}

fun lastSyncText(last: LastSync?): String {
    if (last == null) return tr("Last upload: none yet", "Dernier envoi : aucun pour l'instant")
    val at = formatDateTime(last.atMs)
    return when (last.kind) {
        LastSync.Kind.OK -> tr("Last upload: $at", "Dernier envoi : $at") + " (${count(last.value.toInt(), "log", "logs")})"
        LastSync.Kind.CLOCK_SKEW -> tr(
            "Last attempt: $at, refused because the phone's clock is off by ${abs(last.value) / 1000} s",
            "Dernier essai : $at, refusé car l'horloge du téléphone est décalée de ${abs(last.value) / 1000} s"
        )
        LastSync.Kind.OFFLINE ->
            tr("Last attempt: $at, failed (network or server)", "Dernier essai : $at, échec (réseau ou serveur)")
    }
}

private fun offline(reason: String?) =
    tr("No connection or server unreachable", "Pas de connexion ou serveur injoignable") +
        (reason?.let { " ($it)" } ?: "") + "."

private fun duration(ms: Long) = String.format(uiLocale, "%.1f s", ms / 1000.0)
