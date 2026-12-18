package com.lucasbarros.nitrate.recommender.hybrid;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Curadoria e tradução de keywords temáticas do TMDB para português natural.
 *
 * - Filtra ruído geográfico/metadado do TMDB (ex.: "los angeles, california", "complex", "sequel")
 *   para que não distorça o scoring nem apareça nas justificativas;
 * - Traduz keywords cinematográficas relevantes para expressões naturais em pt-BR;
 * - Keywords em inglês fora do dicionário ainda podem ajudar na similaridade interna, mas NUNCA
 *   vazam cruas em inglês nas explicações ao usuário.
 */
public final class KeywordTranslator {

    private KeywordTranslator() {}

    /** Keywords genéricas demais, geográficas ou de metadado técnico que geram ruído. */
    private static final Set<String> NOISE = Set.of(
            "aftercreditsstinger", "duringcreditsstinger", "3d", "imax", "remake", "sequel", "prequel",
            "reboot", "spin off", "spinoff", "woman director", "independent film", "based on novel or book",
            "based on true story", "based on comic", "based on video game", "based on play or musical",
            "complex", "flashback", "friendship", "family", "love", "death", "murder", "violence",
            "hospital", "california", "los angeles, california", "new york city", "new york",
            "london, england", "paris, france", "tokyo, japan", "chicago, illinois", "texas",
            "san francisco, california", "boston, massachusetts", "las vegas, nevada", "miami, florida",
            "usa", "england", "france", "italy", "germany", "japan", "south korea",
            "male protagonist", "female protagonist", "teenager", "high school", "college",
            "husband wife relationship", "father son relationship", "mother daughter relationship",
            "brother brother relationship", "father daughter relationship", "mother son relationship",
            "bare chested male", "nudity", "sex", "profanity", "blood", "gun", "car", "dog", "cat",
            "night", "rain", "hotel", "bar", "restaurant", "airplane", "train", "beach", "forest",
            "1970s", "1980s", "1990s", "2000s", "2010s", "2020s", "1960s", "1950s", "20th century"
    );

    /**
     * Keywords válidas para o cálculo interno de similaridade (não alteram o ranking),
     * mas genéricas ou vagas demais para serem exibidas como justificativa ao usuário.
     */
    private static final Set<String> VAGUE_FOR_EXPLANATION = Set.of(
            "philosophical", "existentialism", "slow burn", "ambition", "identity",
            "greed", "guilt", "redemption", "loneliness", "isolation", "moral dilemma",
            "studio ghibli", "anti hero"
    );

    /**
     * Traduções em pt-BR que são substantivos abstratos soltos e NÃO devem abrir uma frase
     * sozinhos (ex.: evitar "Obsessão com Ryan Gosling no elenco...").
     */
    private static final Set<String> ABSTRACT_NOUN_PHRASES = Set.of(
            "obsessão", "traição", "vingança", "solidão", "isolamento", "redenção",
            "espionagem", "sobrevivência", "conspirações", "investigação", "investigação policial",
            "investigação criminal", "paranoia e tensão psicológica", "culpa e redenção",
            "ambição extrema", "ganância e poder", "corrupção e poder", "corrupção policial",
            "infiltração policial", "luto e superação", "ocultismo", "possessão e ocultismo",
            "mitologia", "máfia", "máfia e crime organizado", "crime organizado",
            "sátira social", "crítica social", "crítica ao capitalismo", "desigualdade social",
            "conflito de classes", "sequestros e tensão", "humor ácido", "body horror"
    );

    /** Tradução de keywords cinematográficas de alto sinal para frases naturais em português. */
    private static final Map<String, String> PT_BR = Map.ofEntries(
            // Crime, suspense e investigação
            Map.entry("neo-noir", "neo-noir"),
            Map.entry("film noir", "cinema noir"),
            Map.entry("noir", "atmosfera noir"),
            Map.entry("gangster", "crime organizado"),
            Map.entry("mafia", "máfia e crime organizado"),
            Map.entry("organized crime", "crime organizado"),
            Map.entry("mobster", "máfia"),
            Map.entry("detective", "investigação policial"),
            Map.entry("police", "dramas policiais"),
            Map.entry("police investigation", "investigação policial"),
            Map.entry("investigation", "investigação"),
            Map.entry("criminal investigation", "investigação criminal"),
            Map.entry("serial killer", "caçada a serial killers"),
            Map.entry("murder mystery", "mistérios de assassinato"),
            Map.entry("whodunit", "mistérios de investigação"),
            Map.entry("private detective", "detetives particulares"),
            Map.entry("heist", "assaltos e golpes"),
            Map.entry("bank robbery", "assaltos planejados"),
            Map.entry("con artist", "golpes e trapaças"),
            Map.entry("corruption", "corrupção e poder"),
            Map.entry("police corruption", "corrupção policial"),
            Map.entry("undercover", "infiltração policial"),
            Map.entry("undercover cop", "agentes infiltrados"),
            Map.entry("hitman", "assassinos de aluguel"),
            Map.entry("assassin", "assassinos profissionais"),
            Map.entry("cartel", "tráfico e fronteiras"),
            Map.entry("drug cartel", "cartéis e tensão policial"),
            Map.entry("kidnapping", "sequestros e tensão"),
            Map.entry("hostage", "situações de reféns"),
            Map.entry("prison", "dramas prisionais"),
            Map.entry("prison escape", "fugas de prisão"),
            Map.entry("courtroom", "dramas de tribunal"),
            Map.entry("trial", "julgamentos e tribunal"),
            Map.entry("lawyer", "dramas jurídicos"),
            Map.entry("jury", "dramas de júri"),

            // Psicológico, drama humano e tensão
            Map.entry("obsession", "obsessão"),
            Map.entry("paranoia", "paranoia e tensão psicológica"),
            Map.entry("psychological thriller", "suspense psicológico"),
            Map.entry("mind game", "jogos mentais"),
            Map.entry("mindfuck", "narrativas labirínticas"),
            Map.entry("plot twist", "reviravoltas narrativas"),
            Map.entry("unreliable narrator", "narradores não confiáveis"),
            Map.entry("identity", "crises de identidade"),
            Map.entry("memory", "memória e identidade"),
            Map.entry("amnesia", "memória e mistério"),
            Map.entry("trauma", "traumas e dramas íntimos"),
            Map.entry("grief", "luto e superação"),
            Map.entry("loneliness", "solidão"),
            Map.entry("isolation", "isolamento"),
            Map.entry("revenge", "vingança"),
            Map.entry("betrayal", "traição"),
            Map.entry("guilt", "culpa e redenção"),
            Map.entry("redemption", "redenção"),
            Map.entry("ambition", "ambição extrema"),
            Map.entry("greed", "ganância e poder"),
            Map.entry("moral dilemma", "dilemas morais"),
            Map.entry("existentialism", "questões existenciais"),
            Map.entry("philosophical", "cinema reflexivo"),
            Map.entry("slow burn", "tensão crescente"),
            Map.entry("dark comedy", "humor ácido"),
            Map.entry("satire", "sátira social"),
            Map.entry("social commentary", "crítica social"),
            Map.entry("class struggle", "conflito de classes"),
            Map.entry("class differences", "desigualdade social"),
            Map.entry("capitalism", "crítica ao capitalismo"),
            Map.entry("journalism", "jornalismo investigativo"),
            Map.entry("whistleblower", "denúncias e bastidores de poder"),
            Map.entry("conspiracy", "conspirações"),
            Map.entry("political thriller", "suspense político"),
            Map.entry("espionage", "espionagem"),
            Map.entry("cold war", "Guerra Fria e espionagem"),
            Map.entry("cia", "espionagem e inteligência"),
            Map.entry("coming of age", "histórias de amadurecimento"),
            Map.entry("dysfunctional family", "conflitos familiares"),

            // Ficção científica, fantasia e aventura
            Map.entry("artificial intelligence", "inteligência artificial"),
            Map.entry("ai", "inteligência artificial"),
            Map.entry("cyberpunk", "universos cyberpunk"),
            Map.entry("dystopia", "futuros distópicos"),
            Map.entry("post-apocalyptic", "cenários pós-apocalípticos"),
            Map.entry("time travel", "viagens no tempo"),
            Map.entry("time loop", "loops temporais"),
            Map.entry("alternate reality", "realidades alternativas"),
            Map.entry("parallel universe", "universos paralelos"),
            Map.entry("multiverse", "multiverso"),
            Map.entry("space", "exploração espacial"),
            Map.entry("space travel", "exploração espacial"),
            Map.entry("space race", "corrida espacial"),
            Map.entry("moon landing", "missão à Lua"),
            Map.entry("moon", "missão à Lua"),
            Map.entry("apollo 11", "missão Apollo 11"),
            Map.entry("nasa", "missões espaciais"),
            Map.entry("outer space", "espaço sideral"),
            Map.entry("astronaut", "missões espaciais"),
            Map.entry("biography", "dramas biográficos"),
            Map.entry("biopic", "dramas biográficos"),
            Map.entry("alien", "contato alienígena"),
            Map.entry("first contact", "primeiro contato"),
            Map.entry("extraterrestrial", "vida extraterrestre"),
            Map.entry("robot", "robôs e humanidade"),
            Map.entry("android", "androides e consciência"),
            Map.entry("simulation", "realidade simulada"),
            Map.entry("virtual reality", "realidade virtual"),
            Map.entry("sci-fi", "ficção científica"),
            Map.entry("survival", "sobrevivência"),
            Map.entry("nature", "conflito entre natureza e humanidade"),
            Map.entry("environment", "defesa da natureza"),
            Map.entry("environmentalism", "defesa da natureza"),
            Map.entry("deforestation", "desmatamento e natureza"),
            Map.entry("ecology", "equilíbrio ambiental"),
            Map.entry("spirit", "espíritos e fantasia"),
            Map.entry("forest spirit", "espíritos da floresta"),
            Map.entry("curse", "maldições e fantasia"),
            Map.entry("expedition", "grandes expedições"),
            Map.entry("treasure hunt", "caça ao tesouro"),
            Map.entry("magic", "magia e fantasia"),
            Map.entry("mythology", "mitologia"),
            Map.entry("superhero", "super-heróis"),
            Map.entry("anti hero", "anti-heróis"),

            // Terror e sobrenatural
            Map.entry("supernatural", "terror sobrenatural"),
            Map.entry("haunted house", "casas assombradas"),
            Map.entry("ghost", "histórias de fantasmas"),
            Map.entry("possession", "possessão e ocultismo"),
            Map.entry("occult", "ocultismo"),
            Map.entry("cult", "seitas e mistério"),
            Map.entry("slasher", "terror slasher"),
            Map.entry("monster", "criaturas e monstros"),
            Map.entry("zombie", "zumbis e sobrevivência"),
            Map.entry("vampire", "vampiros"),
            Map.entry("cosmic horror", "terror cósmico"),
            Map.entry("folk horror", "terror folclórico"),
            Map.entry("body horror", "body horror"),

            // Cinema, arte, guerra, faroeste e música
            Map.entry("musical", "musicais"),
            Map.entry("jazz", "música e jazz"),
            Map.entry("musician", "bastidores da música"),
            Map.entry("cinema", "cinema sobre cinema"),
            Map.entry("filmmaking", "bastidores do cinema"),
            Map.entry("world war ii", "Segunda Guerra Mundial"),
            Map.entry("world war i", "Primeira Guerra Mundial"),
            Map.entry("vietnam war", "Guerra do Vietnã"),
            Map.entry("anti-war", "dramas antiguerra"),
            Map.entry("spaghetti western", "faroeste clássico"),
            Map.entry("outlaw", "foras da lei"),
            Map.entry("bounty hunter", "caçadores de recompensa"),
            Map.entry("samurai", "cinema de samurai"),
            Map.entry("martial arts", "artes marciais"),
            Map.entry("kung fu", "artes marciais"),
            Map.entry("anime", "animação japonesa"),
            Map.entry("studio ghibli", "animação autoral"),
            Map.entry("sports", "dramas esportivos"),
            Map.entry("boxing", "boxe e superação"),
            Map.entry("racing", "automobilismo e velocidade"),
            Map.entry("road movie", "filmes de estrada"),
            Map.entry("romance", "romances intensos"),
            Map.entry("forbidden love", "amores proibidos")
    );

    public static boolean isNoise(String keyword) {
        if (keyword == null || keyword.isBlank()) return true;
        String norm = normalize(keyword);
        if (norm.length() < 3) return true;
        if (NOISE.contains(norm)) return true;
        // Filtra padrões geográficos do TMDB ("city, state" ou "city, country")
        return norm.contains(", ");
    }

    /**
     * Traduz a keyword para uma expressão natural em português, ou retorna null se não estiver
     * mapeada ou se for vaga demais para justificar uma recomendação ao usuário.
     */
    public static String translateForExplanation(String keyword) {
        if (isNoise(keyword)) return null;
        String norm = normalize(keyword);
        if (VAGUE_FOR_EXPLANATION.contains(norm)) return null;
        return PT_BR.get(norm);
    }

    /**
     * Indica se a expressão traduzida pode abrir uma frase sozinha com naturalidade
     * (ex.: "dramas policiais" sim; "obsessão" ou "traição" não).
     */
    public static boolean canOpenSentence(String translatedPhrase) {
        if (translatedPhrase == null || translatedPhrase.isBlank()) return false;
        return !ABSTRACT_NOUN_PHRASES.contains(normalize(translatedPhrase));
    }

    private static String normalize(String s) {
        return s.trim().toLowerCase(Locale.ROOT);
    }
}
