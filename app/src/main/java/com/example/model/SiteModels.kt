package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class SiteCategory(
    val id: String,
    val label: String,
    val shortDescription: String
) {
    SAAS("saas", "SaaS App", "Product landing & pricing"),
    PORTFOLIO("portfolio", "Portfolio", "Studio & creator showcase"),
    STORE("store", "Store", "Modern product storefront"),
    RESTAURANT("restaurant", "Bistro", "Menu, story & booking"),
    EVENT("event", "Event", "Launch & RSVP schedule"),
    BIO("bio", "Link Bio", "Personal creator hub"),
    TUTOR("tutor", "Tutor", "Course & coaching site"),
    CUSTOM("custom", "Custom", "Build anything from scratch");

    companion object {
        fun fromId(raw: String): SiteCategory =
            entries.firstOrNull { it.id == raw } ?: CUSTOM
    }
}

enum class AiPersona(
    val id: String,
    val label: String,
    val defaultGreeting: String,
    val systemBehavior: String
) {
    SUPPORT(
        id = "support",
        label = "Support AI",
        defaultGreeting = "Hi! Ask me anything about this website, services, or FAQs.",
        systemBehavior = "a helpful, concise customer support assistant who answers visitor questions accurately based on the website details"
    ),
    GUIDE(
        id = "guide",
        label = "Site Guide",
        defaultGreeting = "Welcome! I can help you explore highlights, features, and next steps.",
        systemBehavior = "a friendly interactive guide who helps visitors navigate the site, understand offerings, and take action"
    ),
    SALES(
        id = "sales",
        label = "Concierge",
        defaultGreeting = "Looking for the best fit? Tell me your goal and I'll recommend an option.",
        systemBehavior = "a sharp, non-pushy sales concierge who helps visitors pick the right plan, product, or service"
    ),
    TUTOR(
        id = "tutor",
        label = "Smart Tutor",
        defaultGreeting = "Need help learning or brainstorming? Ask me any question!",
        systemBehavior = "an encouraging tutor and expert helper who explains concepts clearly in short, actionable replies"
    );

    companion object {
        fun fromId(raw: String): AiPersona =
            entries.firstOrNull { it.id == raw } ?: GUIDE
    }
}

data class StarterTemplate(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: SiteCategory,
    val persona: AiPersona,
    val prompt: String
)

val StarterTemplates: List<StarterTemplate> = listOf(
    StarterTemplate(
        id = "coffee_roasters",
        title = "Velvet Roast",
        subtitle = "Specialty cafe & menu",
        category = SiteCategory.RESTAURANT,
        persona = AiPersona.GUIDE,
        prompt = "Build a warm editorial specialty coffee shop website called Velvet Roast featuring single-origin pour-overs, pastries, morning hours, location card, and a table reservation section."
    ),
    StarterTemplate(
        id = "ai_saas",
        title = "PulseFlow",
        subtitle = "SaaS product launch",
        category = SiteCategory.SAAS,
        persona = AiPersona.SALES,
        prompt = "Build a crisp modern SaaS landing page called PulseFlow for a team workflow automation app with an interactive pricing toggle (Monthly/Yearly), feature bento grid, testimonials, and a waitlist signup form."
    ),
    StarterTemplate(
        id = "design_studio",
        title = "Kova Studio",
        subtitle = "Creative portfolio",
        category = SiteCategory.PORTFOLIO,
        persona = AiPersona.GUIDE,
        prompt = "Build a minimalist creative design agency portfolio called Kova Studio with bold typography, selected case studies grid, studio process steps, awards strip, and an interactive contact inquiry form."
    ),
    StarterTemplate(
        id = "coding_tutor",
        title = "Orbit Academy",
        subtitle = "Online course hub",
        category = SiteCategory.TUTOR,
        persona = AiPersona.TUTOR,
        prompt = "Build an inspiring online coding and AI bootcamp page called Orbit Academy with curriculum tracks, live mentor cards, student project showcase, FAQ accordion, and enrollment call-to-action."
    )
)

@Keep
@IgnoreExtraProperties
data class SiteProject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val prompt: String = "",
    val category: String = SiteCategory.CUSTOM.id,
    val htmlContent: String = "",
    val slug: String = "",
    val aiEnabled: Boolean = true,
    val aiPersona: String = AiPersona.GUIDE.id,
    val aiGreeting: String = AiPersona.GUIDE.defaultGreeting,
    val published: Boolean = false,
    val version: Long = 1L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PublishedSite(
    @DocumentId val slug: String = "",
    val ownerId: String = "",
    val ownerName: String = "",
    val siteId: String = "",
    val title: String = "",
    val summary: String = "",
    val category: String = SiteCategory.CUSTOM.id,
    val htmlContent: String = "",
    val aiEnabled: Boolean = true,
    val aiPersona: String = AiPersona.GUIDE.id,
    val aiGreeting: String = AiPersona.GUIDE.defaultGreeting,
    val version: Long = 1L,
    val views: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface GenerationState {
    data object Idle : GenerationState
    data class Generating(val stageLabel: String, val charCount: Int, val isRefining: Boolean) : GenerationState
    data class Error(val message: String) : GenerationState
}
