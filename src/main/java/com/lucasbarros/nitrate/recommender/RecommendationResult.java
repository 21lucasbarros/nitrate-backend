package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.Movie;

import java.util.List;

public class RecommendationResult {
    private Movie movie;
    private double score;
    private List<String> reasons;
    private List<ExplanationFactor> factors;
    private String explanation;

    public RecommendationResult(Movie movie, double score, List<String> reasons) {
        this(movie, score, reasons, List.of(), null);
    }

    public RecommendationResult(Movie movie, double score, List<String> reasons, List<ExplanationFactor> factors) {
        this(movie, score, reasons, factors, null);
    }

    public RecommendationResult(Movie movie, double score, List<String> reasons,
                                List<ExplanationFactor> factors, String explanation) {
        this.movie = movie;
        this.score = score;
        this.reasons = reasons;
        this.factors = factors == null ? List.of() : List.copyOf(factors);
        this.explanation = explanation;
    }

    public Movie getMovie() {
        return movie;
    }

    public double getScore() {
        return score;
    }

    public List<String> getReasons() {
        return reasons;
    }

    public List<ExplanationFactor> getFactors() {
        return factors;
    }

    public String getExplanation() {
        return explanation;
    }

    public RecommendationResult withExplanation(String explanation) {
        return new RecommendationResult(movie, score, reasons, factors, explanation);
    }
}
