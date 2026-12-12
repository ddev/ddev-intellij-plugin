package de.php_perfect.intellij.ddev.cms;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record CmsInstallationRecipe(
        @NotNull String id,
        @NotNull String displayName,
        @NotNull String projectType,
        @NotNull List<String> configArguments,
        @NotNull List<Step> steps,
        boolean requiresCredentials,
        boolean automaticProjectType,
        @NotNull Launch launch
) {
    public static final String PRIMARY_URL = "${PRIMARY_URL}";
    public static final String PROJECT_NAME = "${PROJECT_NAME}";
    public static final String USERNAME = "${USERNAME}";
    public static final String PASSWORD = "${PASSWORD}";
    public static final String EMAIL = "${EMAIL}";
    public static final String USERNAME_URLENCODED = "${USERNAME_URLENCODED}";
    public static final String LOGIN_TOKEN = "${LOGIN_TOKEN}";
    public static final String LOGIN_TOKEN_URLENCODED = "${LOGIN_TOKEN_URLENCODED}";

    private static final Map<String, CmsInstallationRecipe> RECIPES =
            CmsInstallationRecipeLoader.load("/cms/recipes.json");

    public static @Nullable CmsInstallationRecipe byId(@NotNull String id) {
        return RECIPES.get(id);
    }

    public static @Nullable CmsInstallationRecipe forAutomaticProjectType(@NotNull String projectType) {
        return RECIPES.values().stream()
                .filter(CmsInstallationRecipe::automaticProjectType)
                .filter(recipe -> recipe.projectType().equals(projectType))
                .findFirst().orElse(null);
    }

    public static @NotNull List<CmsInstallationRecipe> all() {
        return RECIPES.values().stream().sorted(Comparator.comparing(CmsInstallationRecipe::displayName)).toList();
    }

    public boolean usesComposerCreateProject() {
        return this.steps.stream().map(Step::arguments)
                .anyMatch(args -> args.size() >= 2 && "composer".equals(args.get(0)) && "create-project".equals(args.get(1)));
    }

    public @NotNull String firstLaunchUrl(@NotNull String primaryUrl, @NotNull String username,
                                          @NotNull String loginToken) {
        if (this.launch.equals(Launch.DEFAULT)) {
            return primaryUrl;
        }
        try {
            final URI primary = URI.create(primaryUrl);
            final String path = this.launch.path() == null ? primary.getPath() : this.launch.path();
            final String query = this.launch.query() == null ? primary.getRawQuery()
                    : this.launch.query().replace(USERNAME_URLENCODED,
                            URLEncoder.encode(username, StandardCharsets.UTF_8))
                    .replace(LOGIN_TOKEN_URLENCODED,
                            URLEncoder.encode(loginToken, StandardCharsets.UTF_8));
            final URI launchUri = new URI(primary.getScheme(), primary.getUserInfo(), primary.getHost(),
                    this.launch.port() == null ? primary.getPort() : this.launch.port(),
                    path, null, null);
            return query == null ? launchUri.toString() : launchUri + "?" + query;
        } catch (IllegalArgumentException | URISyntaxException ignored) {
            return primaryUrl;
        }
    }

    public @NotNull List<String> resolveArguments(@NotNull Step step, @NotNull Context context) {
        return step.arguments().stream().map(argument -> resolve(argument, context)).toList();
    }

    public @NotNull List<FileAction> resolveFileActions(@NotNull Step step, @NotNull Context context) {
        return step.fileActions().stream().map(action -> (FileAction) switch (action) {
            case WriteFile(String relativePath, String content) -> new WriteFile(relativePath, resolve(content, context));
            case MoveContents moveContents -> moveContents;
        }).toList();
    }

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
            "\\$\\{(PRIMARY_URL|PROJECT_NAME|USERNAME|PASSWORD|EMAIL|LOGIN_TOKEN)}");

    private static @NotNull String resolve(@NotNull String value, @NotNull Context context) {
        final Matcher matcher = PLACEHOLDER_PATTERN.matcher(value);
        if (!matcher.find()) {
            return value;
        }
        final StringBuilder result = new StringBuilder(value.length());
        do {
            final String replacement = switch (matcher.group(1)) {
                case "PRIMARY_URL" -> context.primaryUrl();
                case "PROJECT_NAME" -> context.projectName();
                case "USERNAME" -> context.username();
                case "PASSWORD" -> context.password();
                case "EMAIL" -> context.email();
                case "LOGIN_TOKEN" -> context.loginToken();
                default -> matcher.group(0);
            };
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        } while (matcher.find());
        matcher.appendTail(result);
        return result.toString();
    }

    public record Step(@NotNull String title, @NotNull List<String> arguments,
                       @NotNull List<FileAction> fileActions, @Nullable String failureHelp,
                       boolean sensitive) {
    }

    public sealed interface FileAction permits WriteFile, MoveContents {
    }

    public record WriteFile(@NotNull String relativePath, @NotNull String content) implements FileAction {
    }

    public record MoveContents(@NotNull String relativeDirectory) implements FileAction {
    }

    public record Context(@NotNull String projectName, @NotNull String primaryUrl,
                          @NotNull String username, @NotNull String password, @NotNull String email,
                          @NotNull String loginToken) {
        @Override
        public String toString() {
            return "Context[redacted]";
        }
    }

    public record Launch(@Nullable String path, @Nullable Integer port, @Nullable String query) {
        public static final Launch DEFAULT = new Launch(null, null, null);
    }
}
