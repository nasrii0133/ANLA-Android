package com.nasrii0133.anla.analysis

interface DocumentAnalyzer {
    val source: AnalysisSource
    suspend fun analyze(text: String): AnalysisOutcome
}
