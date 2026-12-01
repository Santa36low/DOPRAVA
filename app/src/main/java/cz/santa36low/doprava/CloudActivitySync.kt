package cz.santa36low.doprava

import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Ukládá jednotlivé činnosti odděleně pod účtem řidiče.
 * Trasa a pauzy jsou v podkolekcích, aby se hlavní dokument nevešel
 * do limitu Firestore při dlouhých jízdách.
 */
object CloudActivitySync {
    private fun activityRef(uid: String, activityId: Long) =
        FirebaseFirestore.getInstance().collection("users").document(uid)
            .collection("activities").document(activityId.toString())

    fun upsert(uid: String, activity: ActivityRecord, route: List<Database.RoutePoint>, pauses: List<Database.PauseRecord>) {
        require(uid.isNotBlank()) { "Řidič není přihlášen." }
        val ref = activityRef(uid, activity.id)
        val data = hashMapOf<String, Any?>(
            "localId" to activity.id,
            "type" to activity.type,
            "start" to activity.start,
            "end" to activity.end,
            "note" to activity.note,
            "startLat" to activity.startLat,
            "startLon" to activity.startLon,
            "endLat" to activity.endLat,
            "endLon" to activity.endLon,
            "startPlace" to activity.startPlace,
            "endPlace" to activity.endPlace,
            "company" to activity.company,
            "updatedAt" to System.currentTimeMillis()
        )
        Tasks.await(ref.set(data))

        replaceSubcollection(ref.collection("routePoints"), route.mapIndexed { index, point ->
            index.toString().padStart(6, '0') to mapOf(
                "time" to point.time, "latitude" to point.latitude, "longitude" to point.longitude
            )
        })
        replaceSubcollection(ref.collection("pauses"), pauses.mapIndexed { index, pause ->
            index.toString().padStart(6, '0') to mapOf(
                "localId" to pause.id, "start" to pause.start, "end" to pause.end
            )
        })
    }

    fun delete(uid: String, activityId: Long) {
        require(uid.isNotBlank()) { "Řidič není přihlášen." }
        val ref = activityRef(uid, activityId)
        clearSubcollection(ref.collection("routePoints"))
        clearSubcollection(ref.collection("pauses"))
        Tasks.await(ref.delete())
    }

    private fun replaceSubcollection(
        collection: com.google.firebase.firestore.CollectionReference,
        documents: List<Pair<String, Map<String, Any?>>>
    ) {
        clearSubcollection(collection)
        documents.chunked(400).forEach { chunk ->
            val batch = collection.firestore.batch()
            chunk.forEach { (id, data) -> batch.set(collection.document(id), data) }
            Tasks.await(batch.commit())
        }
    }

    private fun clearSubcollection(collection: com.google.firebase.firestore.CollectionReference) {
        while (true) {
            val snapshot = Tasks.await(collection.limit(400).get())
            if (snapshot.isEmpty) break
            val batch = collection.firestore.batch()
            snapshot.documents.forEach { batch.delete(it.reference) }
            Tasks.await(batch.commit())
            if (snapshot.size() < 400) break
        }
    }
}
