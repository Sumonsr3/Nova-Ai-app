package com.novaai.app.data

enum class OnboardingStep { SOURCE, AI_NAME, USER_NAME, Q1, Q2, Q3, CLOSE, DONE }

data class OnboardingOption(val id: String, val label: String)
data class OnboardingQuestion(val id: String, val text: String, val options: List<OnboardingOption>)

data class OnboardingState(
    val step: OnboardingStep = OnboardingStep.SOURCE,
    val variant: String = "orb",
    val soulId: String = "assistant",
    val aiName: String = "",
    val userName: String = "",
    val sourceId: String = "",
    val answers: Map<String, String> = emptyMap(),
    val currentLine: String = "",
    val awaitingNext: Boolean = false,
)

object Onboarding {
    fun variantForAvatar(avatar: String): String = avatar.lowercase()

    fun nextStep(step: OnboardingStep): OnboardingStep = when (step) {
        OnboardingStep.SOURCE -> OnboardingStep.AI_NAME
        OnboardingStep.AI_NAME -> OnboardingStep.USER_NAME
        OnboardingStep.USER_NAME -> OnboardingStep.Q1
        OnboardingStep.Q1 -> OnboardingStep.Q2
        OnboardingStep.Q2 -> OnboardingStep.Q3
        OnboardingStep.Q3 -> OnboardingStep.CLOSE
        OnboardingStep.CLOSE, OnboardingStep.DONE -> OnboardingStep.DONE
    }

    fun stepLine(state: OnboardingState): String = when (state.step) {
        OnboardingStep.SOURCE -> "আমার কথা কোথা থেকে জেনেছেন?"
        OnboardingStep.AI_NAME -> "আমাকে কী নামে ডাকবেন?"
        OnboardingStep.USER_NAME -> "আপনার নাম কী?"
        OnboardingStep.Q1, OnboardingStep.Q2, OnboardingStep.Q3 ->
            questionFor(state.step)?.text ?: ""
        OnboardingStep.CLOSE -> "সব ঠিক আছে, শুরু করা যাক।"
        OnboardingStep.DONE -> ""
    }

    fun questionFor(step: OnboardingStep): OnboardingQuestion? = when (step) {
        OnboardingStep.Q1 -> OnboardingQuestion("q1", "আমি কীভাবে কথা বলব?", listOf(
            OnboardingOption("formal", "ভদ্রভাবে"), OnboardingOption("friendly", "বন্ধুর মতো")))
        OnboardingStep.Q2 -> OnboardingQuestion("q2", "কোন কাজে বেশি সাহায্য লাগবে?", listOf(
            OnboardingOption("daily", "দৈনন্দিন কাজ"), OnboardingOption("work", "অফিসের কাজ")))
        OnboardingStep.Q3 -> OnboardingQuestion("q3", "উত্তর কেমন হবে?", listOf(
            OnboardingOption("short", "ছোট"), OnboardingOption("detail", "বিস্তারিত")))
        else -> null
    }

    fun reply(variant: String, questionId: String, optionId: String): String = "বুঝেছি, মনে রাখলাম।"

    fun memoryNotes(state: OnboardingState): List<String> {
        val notes = mutableListOf<String>()
        if (state.sourceId.isNotBlank()) notes += "Nova-র কথা জেনেছেন: ${state.sourceId}"
        state.answers.forEach { (q, a) -> notes += "Onboarding $q: $a" }
        return notes
    }
}
