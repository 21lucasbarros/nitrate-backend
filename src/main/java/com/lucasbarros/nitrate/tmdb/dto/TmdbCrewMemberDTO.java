package com.lucasbarros.nitrate.tmdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public class TmdbCrewMemberDTO {
    private Long id;
    private String name;
    // o nome no alfabeto original (o `name` pode vir em inglês, ver NomesEmPortugues)
    @JsonProperty("original_name")
    private String originalName;
    @JsonProperty("profile_path")
    private String profilePath;
    private String job; // se é diretor, produtor, etc

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getOriginalName() { return originalName; }
    public void setOriginalName(String originalName) { this.originalName = originalName; }

    public String getJob() {
        return job;
    }

    public void setJob(String job) {
        this.job = job;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getProfilePath() { return profilePath; }
    public void setProfilePath(String profilePath) { this.profilePath = profilePath; }
}
