package com.example.data

import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.example.model.AiPersona
import com.example.model.PublishedSite
import com.example.model.SiteCategory
import com.example.model.SiteProject
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class SiteRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) {
            "Please sign in with Google before saving or deploying websites."
        }
        return uid
    }

    fun observeMySites(userId: String): Flow<List<SiteProject>> = flow {
        require(userId.isNotBlank()) { "User ID must not be blank." }
        val path = "users/$userId/sites"
        emitAll(
            db.collection("users").document(userId).collection("sites")
                .orderBy("updatedAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        SiteProject::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createSite(
        title: String,
        prompt: String,
        category: SiteCategory,
        htmlContent: String,
        aiEnabled: Boolean,
        aiPersona: AiPersona,
        aiGreeting: String
    ): Result<SiteProject> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val docRef = db.collection("users").document(uid).collection("sites").document()
        val safeTitle = title.trim().ifBlank { "Untitled Site" }.take(80)
        val safePrompt = prompt.trim().ifBlank { "Custom website" }.take(1500)
        val safeHtml = htmlContent.take(700_000)
        val safeGreeting = aiGreeting.trim().take(240)
        val slug = SiteHtmlBuilder.generateSlug(safeTitle)

        return try {
            val payload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "prompt" to safePrompt,
                "category" to category.id,
                "htmlContent" to safeHtml,
                "slug" to slug,
                "aiEnabled" to aiEnabled,
                "aiPersona" to aiPersona.id,
                "aiGreeting" to safeGreeting,
                "published" to false,
                "version" to 1L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            val saved = SiteProject(
                id = docRef.id,
                userId = uid,
                title = safeTitle,
                prompt = safePrompt,
                category = category.id,
                htmlContent = safeHtml,
                slug = slug,
                aiEnabled = aiEnabled,
                aiPersona = aiPersona.id,
                aiGreeting = safeGreeting,
                published = false,
                version = 1L
            )
            Result.success(saved)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path)
            Result.failure(e)
        }
    }

    suspend fun updateSiteContent(
        site: SiteProject,
        newTitle: String,
        newPrompt: String,
        newHtml: String,
        aiEnabled: Boolean,
        aiPersona: AiPersona,
        aiGreeting: String
    ): Result<SiteProject> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val docPath = "users/$uid/sites/${site.id}"
        return try {
            check(site.id.isNotBlank()) { "Site ID is missing." }
            check(uid == site.userId) { "Refusing cross-user update." }
            val safeTitle = newTitle.trim().ifBlank { site.title }.take(80)
            val safePrompt = newPrompt.trim().ifBlank { site.prompt }.take(1500)
            val safeHtml = newHtml.take(700_000)
            val safeGreeting = aiGreeting.trim().take(240)
            val nextVersion = (site.version + 1L).coerceAtMost(10_000L)

            db.collection("users").document(uid).collection("sites").document(site.id)
                .update(
                    mapOf(
                        "title" to safeTitle,
                        "prompt" to safePrompt,
                        "htmlContent" to safeHtml,
                        "aiEnabled" to aiEnabled,
                        "aiPersona" to aiPersona.id,
                        "aiGreeting" to safeGreeting,
                        "version" to nextVersion,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()

            Result.success(
                site.copy(
                    title = safeTitle,
                    prompt = safePrompt,
                    htmlContent = safeHtml,
                    aiEnabled = aiEnabled,
                    aiPersona = aiPersona.id,
                    aiGreeting = safeGreeting,
                    version = nextVersion
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deploySite(site: SiteProject): Result<PublishedSite> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val ownerName = (auth.currentUser?.displayName ?: "Creator").take(80)
        val slug = site.slug.ifBlank { SiteHtmlBuilder.generateSlug(site.title) }
        val pubRef = db.collection("published_sites").document(slug)
        val privateRef = db.collection("users").document(uid).collection("sites").document(site.id)

        return try {
            check(site.id.isNotBlank()) { "Site must be saved before deploying." }
            check(uid == site.userId) { "Refusing cross-user deploy." }

            val existingDoc = pubRef.get().await()
            val summary = SiteHtmlBuilder.buildSummaryFromPrompt(site.prompt)
            val safeHtml = site.htmlContent.take(700_000)
            val existingOwner = existingDoc.getString("ownerId")
            val existingViews = (existingDoc.getLong("views") ?: 0L).coerceAtLeast(0L)

            if (existingDoc.exists() && existingOwner == uid) {
                pubRef.update(
                    mapOf(
                        "ownerName" to ownerName,
                        "title" to site.title.take(80),
                        "summary" to summary,
                        "category" to site.category,
                        "htmlContent" to safeHtml,
                        "aiEnabled" to site.aiEnabled,
                        "aiPersona" to site.aiPersona,
                        "aiGreeting" to site.aiGreeting.take(240),
                        "version" to site.version,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                val targetSlug = if (existingDoc.exists() && existingOwner != uid) {
                    SiteHtmlBuilder.generateSlug(site.title)
                } else {
                    slug
                }
                val finalPubRef = db.collection("published_sites").document(targetSlug)
                finalPubRef.set(
                    mapOf(
                        "ownerId" to uid,
                        "ownerName" to ownerName,
                        "siteId" to site.id,
                        "title" to site.title.take(80),
                        "summary" to summary,
                        "category" to site.category,
                        "htmlContent" to safeHtml,
                        "aiEnabled" to site.aiEnabled,
                        "aiPersona" to site.aiPersona,
                        "aiGreeting" to site.aiGreeting.take(240),
                        "version" to site.version,
                        "views" to 0L,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()

                privateRef.update(
                    mapOf(
                        "slug" to targetSlug,
                        "published" to true,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()

                return Result.success(
                    PublishedSite(
                        slug = targetSlug,
                        ownerId = uid,
                        ownerName = ownerName,
                        siteId = site.id,
                        title = site.title.take(80),
                        summary = summary,
                        category = site.category,
                        htmlContent = safeHtml,
                        aiEnabled = site.aiEnabled,
                        aiPersona = site.aiPersona,
                        aiGreeting = site.aiGreeting.take(240),
                        version = site.version,
                        views = 0L
                    )
                )
            }

            privateRef.update(
                mapOf(
                    "published" to true,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(
                PublishedSite(
                    slug = slug,
                    ownerId = uid,
                    ownerName = ownerName,
                    siteId = site.id,
                    title = site.title.take(80),
                    summary = summary,
                    category = site.category,
                    htmlContent = safeHtml,
                    aiEnabled = site.aiEnabled,
                    aiPersona = site.aiPersona,
                    aiGreeting = site.aiGreeting.take(240),
                    version = site.version,
                    views = existingViews
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, pubRef.path)
            Result.failure(e)
        }
    }

    suspend fun unpublishSite(site: SiteProject): Result<Unit> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val pubPath = "published_sites/${site.slug}"
        return try {
            if (site.slug.isNotBlank()) {
                val pubRef = db.collection("published_sites").document(site.slug)
                val snap = pubRef.get().await()
                if (snap.exists() && snap.getString("ownerId") == uid) {
                    pubRef.delete().await()
                }
            }
            db.collection("users").document(uid).collection("sites").document(site.id)
                .update(
                    mapOf(
                        "published" to false,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, pubPath)
            Result.failure(e)
        }
    }

    suspend fun deleteSite(site: SiteProject): Result<Unit> {
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val docPath = "users/$uid/sites/${site.id}"
        return try {
            if (site.published && site.slug.isNotBlank()) {
                val pubRef = db.collection("published_sites").document(site.slug)
                val snap = pubRef.get().await()
                if (snap.exists() && snap.getString("ownerId") == uid) {
                    pubRef.delete().await()
                }
            }
            db.collection("users").document(uid).collection("sites").document(site.id)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun getPublishedSite(rawSlug: String): Result<PublishedSite> {
        val slug = SiteHtmlBuilder.extractSlugFromInput(rawSlug)
            ?: return Result.failure(IllegalArgumentException("Enter a valid share link or slug (letters, numbers, hyphens)."))
        val path = "published_sites/$slug"
        return try {
            requireUserId()
            val snap = db.collection("published_sites").document(slug).get().await()
            if (!snap.exists()) {
                return Result.failure(NoSuchElementException("No live site found for \"$slug\". Check the link or ask the owner to deploy it."))
            }
            val site = snap.toObject(
                PublishedSite::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalStateException("Could not read published site."))
            Result.success(site)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun incrementViews(slug: String, currentViews: Long): Result<Long> {
        val path = "published_sites/$slug"
        return try {
            requireUserId()
            val next = (currentViews + 1L).coerceAtMost(100_000_000L)
            db.collection("published_sites").document(slug)
                .update("views", next)
                .await()
            Result.success(next)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
