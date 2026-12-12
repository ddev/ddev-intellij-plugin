package de.php_perfect.intellij.ddev.wordpress;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.configurations.GeneralCommandLine;
import com.intellij.execution.configurations.PtyCommandLine;
import com.intellij.execution.process.ProcessOutput;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.cmd.CommandFailedException;
import de.php_perfect.intellij.ddev.cmd.Ddev;
import de.php_perfect.intellij.ddev.cmd.Description;
import de.php_perfect.intellij.ddev.cmd.ProcessExecutor;
import de.php_perfect.intellij.ddev.cmd.Runner;
import de.php_perfect.intellij.ddev.settings.DdevSettingsState;
import de.php_perfect.intellij.ddev.state.DdevStateManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class WordPressImportReconciler {
    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("\\w+");
    private static final int COMMAND_TIMEOUT = 300_000;
    private static final String REGEX_SPECIAL = ".\\+*?[^]$(){}=!<>|:-";
    // An origin ends where the hostname or path segment ends; "example.com." at the end of a sentence still matches.
    private static final String ORIGIN_END = "(?![\\w@-]|\\.\\w|:\\d)";
    // Read evaluated configuration (including wp-config-ddev.php) before WordPress needs its tables.
    private static final String PREFIX_COMMAND = "WP_CLI::add_command('ddev-integration-prefix', "
            + "static function () { WP_CLI::line($GLOBALS['table_prefix']); }, "
            + "['when' => 'after_wp_config_load']);";
    private static final String CMD_MYSQL = "mysql";
    private static final String TABLE_OPTIONS = "options";
    private static final List<String> PREFIXED_USERMETA_KEYS = List.of(
            "capabilities", "user_level", "user-settings", "user-settings-time",
            "dashboard_quick_press_last_post_id", "autosave_draft_ids",
            "media_library_mode", "persisted_preferences"
    );

    private WordPressImportReconciler() {
    }

    public static void reconcile(@NotNull Project project, @NotNull String workingDirectory,
                                 @NotNull String projectName) {
        final String binary = DdevStateManager.getInstance(project).getState().getDdevBinary();
        if (binary == null || binary.isBlank()) {
            return;
        }

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                final List<String> tables = executeLines(binary, workingDirectory,
                        List.of(CMD_MYSQL, "-Nse", "SHOW TABLES;"));
                final String targetPrefix = configuredPrefix(project, binary, workingDirectory);
                final String prefix = selectPrefix(tables, targetPrefix);
                if (prefix == null) {
                    return;
                }

                final String urlRows = execute(binary, workingDirectory, List.of(CMD_MYSQL, "-Nse",
                        "SELECT option_name, option_value FROM `" + prefix + TABLE_OPTIONS
                                + "` WHERE option_name IN ('siteurl', 'home');"));
                final String sourceUrl = resolveSourceUrlFromRows(urlRows);
                final Description description = Ddev.getInstance().describeProject(binary, project, projectName);
                final String targetUrl = description.getPrimaryUrl();
                if (targetUrl == null || targetUrl.isBlank()) {
                    return;
                }

                final Target target = new Target(project, binary, workingDirectory);
                ApplicationManager.getApplication().invokeLater(() -> reconcileOnEdt(
                        target, tables, prefix, targetPrefix, sourceUrl, targetUrl), project.getDisposed());
            } catch (CommandFailedException | ExecutionException exception) {
                ApplicationManager.getApplication().invokeLater(() -> Messages.showErrorDialog(project,
                        DdevIntegrationBundle.message("wordpress.import.inspect.failed"),
                        DdevIntegrationBundle.message("wordpress.import.failed.title")), project.getDisposed());
            }
        });
    }

    record Target(@NotNull Project project, @NotNull String binary, @NotNull String workingDirectory) {
    }

    static void reconcileOnEdt(@NotNull Target target, @NotNull List<String> tables,
                               @NotNull String prefix, @NotNull String targetPrefix,
                               @NotNull String siteUrl, @NotNull String targetUrl) {
        if (!prefix.equals(selectPrefix(tables, targetPrefix))) {
            return;
        }
        final Project project = target.project();
        final DdevSettingsState settings = DdevSettingsState.getInstance(project);
        final Runnable reconcileUrl = () -> reconcileUrl(project, target.binary(), target.workingDirectory(),
                siteUrl, targetUrl);

        if (!targetPrefix.equals(prefix)) {
            if (shouldApply(project, WordPressImportPolicy.fromValue(settings.wordpressTablePrefixImportPolicy),
                    DdevIntegrationBundle.message("wordpress.import.prefix.message", prefix, targetPrefix), true)) {
                final String sql = buildPrefixRenameSql(tables, prefix, targetPrefix);
                if (!sql.isBlank()) {
                    runOnSuccess(project, target.binary(), target.workingDirectory(), "Update WordPress table prefix",
                            List.of(CMD_MYSQL, "-e", sql), reconcileUrl);
                }
            }

            // WP-CLI follows wp-config.php's prefix. It cannot safely update URLs until the imported
            // tables have been reconciled with that configured prefix.
            return;
        }

        reconcileUrl.run();
    }

    static @NotNull String configuredPrefix(@NotNull Project project, @NotNull String binary,
                                             @NotNull String workingDirectory)
            throws ExecutionException, CommandFailedException {
        final String prefix = execute(binary, workingDirectory,
                List.of("wp", "--exec=" + PREFIX_COMMAND, "ddev-integration-prefix")).trim();
        if (!SAFE_IDENTIFIER.matcher(prefix).matches()) {
            throw new CommandFailedException("Cannot determine the configured WordPress table prefix");
        }
        return prefix;
    }

    private static void reconcileUrl(@NotNull Project project, @NotNull String binary,
                                     @NotNull String workingDirectory, @NotNull String siteUrl,
                                     @NotNull String targetUrl) {
        final Runnable flushRewrites = () -> runOnSuccess(project, binary, workingDirectory,
                "Flush WordPress rewrite rules", List.of("wp", "rewrite", "flush"), null);
        if (siteUrl.isBlank() || stripTrailingSlashes(siteUrl).equalsIgnoreCase(stripTrailingSlashes(targetUrl))) {
            flushRewrites.run();
            return;
        }

        final DdevSettingsState settings = DdevSettingsState.getInstance(project);
        if (!shouldApply(project, WordPressImportPolicy.fromValue(settings.wordpressUrlImportPolicy),
                DdevIntegrationBundle.message("wordpress.import.url.message", siteUrl, targetUrl), false)) {
            flushRewrites.run();
            return;
        }

        runSequence(project, binary, workingDirectory, "Update WordPress URLs",
                buildSearchReplaceCommands(siteUrl, targetUrl), flushRewrites);
    }

    private static boolean shouldApply(@NotNull Project project, @NotNull WordPressImportPolicy policy,
                                       @NotNull String message, boolean prefixPolicy) {
        if (policy == WordPressImportPolicy.ALWAYS) {
            return true;
        }
        if (policy == WordPressImportPolicy.NEVER) {
            return false;
        }

        final String[] options = {
                DdevIntegrationBundle.message("wordpress.import.option.no"),
                DdevIntegrationBundle.message("wordpress.import.option.yes"),
                DdevIntegrationBundle.message("wordpress.import.option.always"),
                DdevIntegrationBundle.message("wordpress.import.option.never")
        };
        final int choice = Messages.showDialog(project, message,
                DdevIntegrationBundle.message("wordpress.import.title"), options, 1, Messages.getQuestionIcon());
        persistPolicyChoice(DdevSettingsState.getInstance(project), choice, prefixPolicy);

        return choice == 1 || choice == 2;
    }

    static void persistPolicyChoice(@NotNull DdevSettingsState settings, int choice, boolean prefixPolicy) {
        final String newValue = switch (choice) {
            case 2 -> WordPressImportPolicy.ALWAYS.value();
            case 3 -> WordPressImportPolicy.NEVER.value();
            default -> null;
        };
        if (newValue == null) {
            return;
        }

        if (prefixPolicy) {
            settings.wordpressTablePrefixImportPolicy = newValue;
        } else {
            settings.wordpressUrlImportPolicy = newValue;
        }
    }

    // WP-CLI searches every table starting with the configured prefix, including other installations
    // such as wp_stage_ inside wp_. Disjoint installations are safe when the configured site exists.
    static @Nullable String selectPrefix(@NotNull List<String> tables, @NotNull String configured) {
        final List<String> matching = tables.stream().filter(name -> name.startsWith(configured)).toList();
        if (matching.contains(configured + TABLE_OPTIONS) && matching.contains(configured + "posts")) {
            return configured.equals(detectPrefix(matching)) ? configured : null;
        }
        final String source = detectPrefix(tables);
        // Reject unrelated tables in the destination scope before a rename broadens the URL update.
        return source != null && matching.stream().allMatch(name -> name.startsWith(source)) ? source : null;
    }

    static @Nullable String detectPrefix(@NotNull List<String> tables) {
        final Set<String> normalized = tables.stream().map(String::trim).collect(Collectors.toSet());
        final List<String> candidates = normalized.stream()
                .filter(table -> table.endsWith(TABLE_OPTIONS))
                .map(table -> table.substring(0, table.length() - TABLE_OPTIONS.length()))
                .filter(prefix -> SAFE_IDENTIFIER.matcher(prefix).matches()
                        && normalized.contains(prefix + "posts"))
                .sorted(Comparator.comparingInt(String::length))
                .toList();
        if (candidates.isEmpty()) {
            return null;
        }
        // Only a single installation (possibly with numbered multisite tables) is unambiguous.
        final String root = candidates.getFirst();
        final Pattern subsite = Pattern.compile(Pattern.quote(root) + "\\d+_");
        return candidates.stream().skip(1).allMatch(prefix -> subsite.matcher(prefix).matches()) ? root : null;
    }

    static @NotNull String buildPrefixRenameSql(@NotNull List<String> tables, @NotNull String from,
                                                 @NotNull String to) {
        if (!SAFE_IDENTIFIER.matcher(from).matches() || !SAFE_IDENTIFIER.matcher(to).matches()) {
            throw new IllegalArgumentException("Unsafe WordPress table prefix");
        }

        final List<String> renames = new ArrayList<>();
        for (String table : tables.stream().map(String::trim).sorted().toList()) {
            if (table.startsWith(from) && SAFE_IDENTIFIER.matcher(table).matches()) {
                renames.add("`" + table + "` TO `" + to + table.substring(from.length()) + "`");
            }
        }

        final List<String> statements = new ArrayList<>();
        if (!renames.isEmpty()) {
            // Single multi-table RENAME TABLE executes atomically in MySQL/MariaDB.
            statements.add("RENAME TABLE " + String.join(", ", renames));
        }

        statements.add("START TRANSACTION");
        final List<String> subSitePrefixes = findMultisiteSubPrefixes(tables, from);
        // Only {prefix}user_roles is prefix-scoped in options tables (root and multisite sub-sites).
        statements.add(updateRoleOptions(from, to));
        for (String subPrefix : subSitePrefixes) {
            statements.add(updateRoleOptions(from + subPrefix, to + subPrefix));
        }

        final Set<String> normalizedTables = tables.stream().map(String::trim).collect(Collectors.toSet());
        if (normalizedTables.contains(from + "usermeta")) {
            final List<String> metaKeys = prefixedUserKeys(from, subSitePrefixes);
            statements.add("UPDATE `" + to + "usermeta` SET meta_key=CONCAT('" + to
                    + "', SUBSTRING(meta_key," + (from.length() + 1) + ")) WHERE meta_key IN ("
                    + String.join(", ", metaKeys) + ")");
        }
        statements.add("COMMIT");
        return String.join(";", statements) + ";";
    }

    private static String updateRoleOptions(String from, String to) {
        return "UPDATE `" + to + TABLE_OPTIONS + "` SET option_name='" + to
                + "user_roles' WHERE option_name='" + from + "user_roles'";
    }

    private static List<String> prefixedUserKeys(String from, List<String> subSitePrefixes) {
        final List<String> keys = new ArrayList<>();
        for (String suffix : PREFIXED_USERMETA_KEYS) {
            keys.add("'" + from + suffix + "'");
        }
        for (String subPrefix : subSitePrefixes) {
            for (String suffix : PREFIXED_USERMETA_KEYS) {
                keys.add("'" + from + subPrefix + suffix + "'");
            }
        }
        return keys;
    }

    private static @NotNull List<String> findMultisiteSubPrefixes(@NotNull List<String> tables, @NotNull String from) {
        final Pattern subSiteOptions = Pattern.compile("^" + Pattern.quote(from) + "(\\d+_)" + TABLE_OPTIONS + "$");
        final List<String> result = new ArrayList<>();
        for (String table : tables.stream().map(String::trim).sorted().toList()) {
            final Matcher matcher = subSiteOptions.matcher(table);
            if (matcher.matches()) {
                result.add(matcher.group(1));
            }
        }
        return result;
    }

    static @NotNull String resolveSourceUrlFromRows(@NotNull String rowsOutput) {
        final Map<String, String> options = new LinkedHashMap<>();
        String fallback = "";
        for (String rawLine : rowsOutput.lines().toList()) {
            final String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            final int tab = line.indexOf('\t');
            if (tab > 0) {
                options.put(line.substring(0, tab).trim(), line.substring(tab + 1).trim());
            } else if (fallback.isEmpty()) {
                fallback = line;
            }
        }
        final String siteUrl = options.getOrDefault("siteurl", fallback);
        final String homeUrl = options.getOrDefault("home", "");
        return resolveSourceBaseUrl(siteUrl, homeUrl);
    }

    /**
     * Resolves the base URL to replace: for subdirectory core installs ({@code siteurl = home + "/wp"}),
     * replaces {@code home} so {@code home} is updated and the {@code /wp} segment is preserved.
     */
    static @NotNull String resolveSourceBaseUrl(@NotNull String siteUrl, @Nullable String homeUrl) {
        final String cleanSite = stripTrailingSlashes(siteUrl.trim());
        final String cleanHome = homeUrl == null ? "" : stripTrailingSlashes(homeUrl.trim());
        if (cleanSite.isEmpty()) {
            return cleanHome;
        }
        if (cleanHome.isEmpty()) {
            return cleanSite;
        }
        final String normSite = normalizeUrl(cleanSite);
        final String normHome = normalizeUrl(cleanHome);
        if (normSite.equalsIgnoreCase(normHome)
                || normSite.regionMatches(true, 0, normHome + "/", 0, normHome.length() + 1)) {
            return cleanHome;
        }
        return cleanSite;
    }

    private static @NotNull String normalizeUrl(@NotNull String url) {
        return stripTrailingSlashes(url.replaceFirst("^https?://", ""));
    }

    private static @NotNull String stripTrailingSlashes(@NotNull String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    /**
     * Replaces complete origins only, in plain and JSON-escaped ({@code https:\/\/host}) form. The
     * bare hostname also occurs in e-mail addresses, other domains and prose, which must keep pointing
     * at the original site. The first pass rewrites absolute URLs; the second rewrites scheme-relative
     * ones and skips anything preceded by a colon or backslash, so URLs the first pass produced are
     * never matched again even when the target host starts with the source host.
     */
    static @NotNull List<List<String>> buildSearchReplaceCommands(@NotNull String siteUrl,
                                                                   @NotNull String targetUrl) {
        final String host = quoteUrlPath(normalizeUrl(siteUrl)) + ORIGIN_END;
        final String target = stripTrailingSlashes(targetUrl);
        final int schemeEnd = target.indexOf("://");
        final String targetScheme = schemeEnd < 0 ? "https" : target.substring(0, schemeEnd);
        final String targetHost = normalizeUrl(target);
        // ${1} keeps the backreference unambiguous when the target host starts with a digit.
        return List.of(
                regexReplace("https?:(\\\\?/)\\\\?/" + host, targetScheme + ":${1}${1}" + targetHost),
                regexReplace("(?<![:\\\\])(\\\\?/)\\\\?/" + host, "${1}${1}" + targetHost));
    }

    private static @NotNull String quoteUrlPath(@NotNull String value) {
        final StringBuilder quoted = new StringBuilder();
        for (char character : value.toCharArray()) {
            if (character == '/') {
                quoted.append("\\\\?/");
            } else {
                if (REGEX_SPECIAL.indexOf(character) >= 0) {
                    quoted.append('\\');
                }
                quoted.append(character);
            }
        }
        return quoted.toString();
    }

    private static @NotNull List<String> regexReplace(@NotNull String pattern, @NotNull String replace) {
        return List.of("wp", "search-replace", pattern, replace, "--regex", "--skip-columns=guid",
                "--all-tables-with-prefix");
    }

    private static void runSequence(@NotNull Project project, @NotNull String binary,
                                    @NotNull String workingDirectory, @NotNull String title,
                                    @NotNull List<List<String>> commands, @Nullable Runnable afterCompletion) {
        if (commands.isEmpty()) {
            if (afterCompletion != null) {
                afterCompletion.run();
            }
            return;
        }
        runOnSuccess(project, binary, workingDirectory, title, commands.getFirst(),
                () -> runSequence(project, binary, workingDirectory, title,
                        commands.subList(1, commands.size()), afterCompletion));
    }

    private static void runOnSuccess(@NotNull Project project, @NotNull String binary,
                                     @NotNull String workingDirectory, @NotNull String title,
                                     @NotNull List<String> arguments, @Nullable Runnable afterCompletion) {
        final PtyCommandLine commandLine = new PtyCommandLine();
        commandLine.setExePath(binary);
        commandLine.addParameters(arguments);
        commandLine.setWorkDirectory(workingDirectory);
        commandLine.setCharset(StandardCharsets.UTF_8);
        commandLine.withEnvironment("DDEV_NONINTERACTIVE", "true");
        Runner.getInstance(project).runOnSuccess(commandLine, title, afterCompletion);
    }

    private static @NotNull List<String> executeLines(@NotNull String binary,
                                                       @NotNull String workingDirectory,
                                                       @NotNull List<String> arguments)
            throws ExecutionException, CommandFailedException {
        final String output = execute(binary, workingDirectory, arguments);
        return output.lines().filter(line -> !line.isBlank()).toList();
    }

    private static @NotNull String execute(@NotNull String binary,
                                           @NotNull String workingDirectory, @NotNull List<String> arguments)
            throws ExecutionException, CommandFailedException {
        final ArrayList<String> command = new ArrayList<>();
        command.add(binary);
        command.addAll(arguments);
        final GeneralCommandLine commandLine = new GeneralCommandLine(command)
                .withWorkDirectory(workingDirectory)
                .withEnvironment("DDEV_NONINTERACTIVE", "true");
        final ProcessOutput output = ProcessExecutor.getInstance().executeCommandLine(
                commandLine, COMMAND_TIMEOUT, false);
        if (output.isCancelled() || output.isTimeout() || output.getExitCode() != 0) {
            throw new CommandFailedException("Command failed: " + commandLine.getCommandLineString());
        }
        return output.getStdout();
    }
}
