package com.lucasbarros.nitrate.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Autowired
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    @Autowired
    private CustomUserDetailsService userDetailsService;

    @Autowired
    private RateLimiter rateLimiter;

    @Autowired
    private AdminAccess adminAccess;

    @Autowired
    private ClientIp clientIp;

    // origens do front separadas por vírgula, exatas (ex.: "https://nitrate.com.br,https://www.nitrate.com.br").
    // Sem curingas: a sessão vai em cookie (allowCredentials), e um curinga deixaria outro site usá-la
    @Value("${cors.allowed-origins:http://localhost:3000}")
    private List<String> allowedOrigins;

    // segredo do /admin/**. Mesmo valor do CRON_SECRET, que é enviado pelas
    // tarefas agendadas como "Authorization: Bearer <segredo>". Vazio = /admin bloqueado.
    @Value("${admin.secret:}")
    private String adminSecret;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))  // essa linha
                // o CSRF do Spring é para sessão de formulário; a sessão em cookie tem o CsrfSessaoFilter
                .csrf(csrf -> csrf.disable())
                // HSTS em toda resposta: atrás do proxy a requisição chega em http, e o padrão do
                // Spring só manda o header em conexões https
                .headers(headers -> headers.httpStrictTransportSecurity(hsts -> hsts
                        .includeSubDomains(true)
                        .maxAgeInSeconds(Duration.ofDays(730).toSeconds())
                        .requestMatcher(AnyRequestMatcher.INSTANCE)))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/auth/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/health").permitAll() // health check do host
                        // erros do próprio Spring (ex.: parâmetro faltando) são encaminhados para /error;
                        // bloqueado, todo 400 virava 401
                        .requestMatchers("/error").permitAll()
                        // cron jobs com o segredo, ou o painel com o token de uma conta admin
                        .requestMatchers("/admin/**").access((autenticacao, contexto) ->
                                new AuthorizationDecision(segredoAdminValido(contexto.getRequest())
                                        || contaAdmin(autenticacao.get())))
                        .requestMatchers(HttpMethod.GET, "/movies/**").permitAll()
                        // o convite de registro de série em conjunto é só de quem convidou e de quem foi marcado
                        .requestMatchers("/series/reviews/invites/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/series/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/people/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/franchises", "/franchises/**").permitAll()
                        // busca global: só dados do catálogo
                        .requestMatchers(HttpMethod.GET, "/search").permitAll()
                        .requestMatchers("/users/me", "/users/me/**").authenticated()
                        .requestMatchers(HttpMethod.GET, "/users/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/reviews/*").permitAll() // recent, featured e /reviews/{id}
                        .requestMatchers(HttpMethod.GET, "/reviews/*/engagement", "/reviews/*/comments").permitAll()
                        .requestMatchers(HttpMethod.GET, "/lists/*").permitAll() // privadas: o serviço confere a dona
                        .requestMatchers(HttpMethod.GET, "/lists/*/comments").permitAll()
                        .anyRequest().authenticated()
                )
                // sem sessão válida responde 401 (o padrão do Spring seria 403)
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authenticationProvider(authenticationProvider())
                // limite de tentativas logo depois do CORS: o 429 sai com os headers de CORS
                .addFilterAfter(new RateLimitFilter(rateLimiter, clientIp), CorsFilter.class)
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                // depois de saber quem é a conta (e se o token veio do cookie)
                .addFilterAfter(new CsrfSessaoFilter(origens()), JwtAuthenticationFilter.class)
                .addFilterAfter(new LimitePorUsuarioFilter(rateLimiter), CsrfSessaoFilter.class);

        return http.build();
    }

    private boolean contaAdmin(Authentication autenticacao) {
        return autenticacao != null
                && autenticacao.getPrincipal() instanceof CustomUserDetails detalhes
                && adminAccess.isAdmin(detalhes.getUser());
    }

    private boolean segredoAdminValido(HttpServletRequest request) {
        if (adminSecret == null || adminSecret.isBlank()) return false;
        String header = request.getHeader("Authorization");
        if (header == null) return false;
        // comparação em tempo constante, para não vazar o segredo pelo tempo de resposta
        return MessageDigest.isEqual(
                header.getBytes(StandardCharsets.UTF_8),
                ("Bearer " + adminSecret).getBytes(StandardCharsets.UTF_8));
    }

    /** as origens do CORS, conferidas: com a sessão em cookie, um curinga não pode passar */
    private List<String> origens() {
        List<String> origens = allowedOrigins.stream().map(String::trim).filter(o -> !o.isEmpty()).toList();
        for (String origem : origens) {
            if (origem.contains("*")) {
                throw new IllegalStateException("cors.allowed-origins (CORS_ALLOWED_ORIGINS) não aceita curingas: " + origem);
            }
        }
        return origens;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origens());
        // o navegador manda o cookie de sessão (e aceita o Set-Cookie do login) só com credenciais
        configuration.setAllowCredentials(true);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        // qualquer header pedido no preflight, o que inclui Authorization, Content-Type, X-Nitrate-Client
        // e X-Nitrate-CSRF (com credenciais, o Spring devolve a lista pedida, e não o curinga)
        configuration.setAllowedHeaders(List.of("*"));
        // o site manda X-Nitrate-Client em todo pedido, então todo GET tem preflight: o navegador
        // guarda a resposta dele por uma hora em vez de repetir a cada requisição
        configuration.setMaxAge(Duration.ofHours(1));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
