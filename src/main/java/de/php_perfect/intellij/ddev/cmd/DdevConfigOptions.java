package de.php_perfect.intellij.ddev.cmd;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Configuration choices published by DDEV's project configuration schema. */
public record DdevConfigOptions(
        @NotNull List<String> projectTypes,
        @NotNull List<String> phpVersions,
        @NotNull List<String> nodejsVersions,
        @NotNull List<String> webserverTypes,
        @NotNull List<String> databases
) {
    public DdevConfigOptions {
        projectTypes = List.copyOf(projectTypes);
        phpVersions = List.copyOf(phpVersions);
        nodejsVersions = List.copyOf(nodejsVersions);
        webserverTypes = List.copyOf(webserverTypes);
        databases = List.copyOf(databases);
    }

    private static final String PROPERTIES_KEY = "properties";

    static @NotNull DdevConfigOptions parse(@NotNull String json) {
        final JsonObject properties = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject(PROPERTIES_KEY);
        if (properties == null) {
            throw new IllegalArgumentException("Missing 'properties' in DDEV configuration schema");
        }
        final List<String> projectTypes = enumValues(properties.getAsJsonObject("type"));
        final List<String> phpVersions = enumValues(properties.getAsJsonObject("php_version")).reversed();
        final List<String> webserverTypes = enumValues(properties.getAsJsonObject("webserver_type"));
        final List<String> nodejsVersions = parseNodejsVersions(properties.getAsJsonObject("nodejs_version"));
        final List<String> databases = parseDatabases(properties.getAsJsonObject("database"));

        return new DdevConfigOptions(projectTypes, phpVersions, nodejsVersions, webserverTypes, databases);
    }

    @NotNull DdevConfigOptions withDefaults(@NotNull DdevConfigOptions defaults) {
        return new DdevConfigOptions(
                this.projectTypes.isEmpty() ? defaults.projectTypes() : this.projectTypes,
                this.phpVersions.isEmpty() ? defaults.phpVersions() : this.phpVersions,
                this.nodejsVersions.isEmpty() ? defaults.nodejsVersions() : this.nodejsVersions,
                this.webserverTypes.isEmpty() ? defaults.webserverTypes() : this.webserverTypes,
                this.databases.isEmpty() ? defaults.databases() : this.databases
        );
    }

    static @NotNull DdevConfigOptions parseSnapshot(@NotNull String json) {
        final JsonObject snapshot = JsonParser.parseString(json).getAsJsonObject();
        return new DdevConfigOptions(
                arrayValues(snapshot, "projectTypes"),
                arrayValues(snapshot, "phpVersions"),
                arrayValues(snapshot, "nodejsVersions"),
                arrayValues(snapshot, "webserverTypes"),
                arrayValues(snapshot, "databases")
        );
    }

    private static @NotNull List<String> parseNodejsVersions(@Nullable JsonObject nodejs) {
        if (nodejs == null) {
            return List.of();
        }
        if (nodejs.has("enum")) {
            return sortNodejsVersions(enumValues(nodejs));
        }
        if (!nodejs.has("anyOf")) {
            return List.of();
        }

        for (final JsonElement choice : nodejs.getAsJsonArray("anyOf")) {
            if (choice.isJsonObject() && choice.getAsJsonObject().has("enum")) {
                return sortNodejsVersions(enumValues(choice.getAsJsonObject()));
            }
        }

        return List.of();
    }

    private static @NotNull List<String> sortNodejsVersions(@NotNull List<String> raw) {
        final List<String> values = raw.stream()
                .filter(value -> !value.isBlank())
                .toList();
        final List<String> result = new ArrayList<>();
        result.addAll(values.stream().filter(value -> value.chars().allMatch(Character::isDigit)).toList().reversed());
        result.addAll(values.stream().filter(value -> !value.chars().allMatch(Character::isDigit)).toList());
        return result;
    }

    private static @NotNull List<String> parseDatabases(@Nullable JsonObject database) {
        if (database == null) {
            return List.of();
        }

        final List<String> result = new ArrayList<>();
        JsonObject branch = database;

        while (branch != null && branch.has("if") && branch.has("then")) {
            appendDatabaseBranch(branch, result);
            branch = nextDatabaseBranch(branch);
        }

        return result;
    }

    private static void appendDatabaseBranch(@NotNull JsonObject branch, @NotNull List<String> result) {
        final String type = extractDatabaseType(branch.getAsJsonObject("if"));
        if (type == null) {
            return;
        }

        final JsonObject thenProperties = branch.getAsJsonObject("then").getAsJsonObject(PROPERTIES_KEY);
        final JsonObject version = thenProperties != null ? thenProperties.getAsJsonObject("version") : null;
        for (final String value : enumValues(version).reversed()) {
            result.add(type + ":" + value);
        }
    }

    private static @Nullable String extractDatabaseType(@NotNull JsonObject condition) {
        final JsonObject conditionProperties = condition.getAsJsonObject(PROPERTIES_KEY);
        final JsonObject typeCondition = conditionProperties != null ? conditionProperties.getAsJsonObject("type") : null;
        return typeCondition != null && typeCondition.has("const")
                ? typeCondition.get("const").getAsString()
                : null;
    }

    private static @Nullable JsonObject nextDatabaseBranch(@NotNull JsonObject branch) {
        return branch.has("else") && branch.get("else").isJsonObject()
                ? branch.getAsJsonObject("else")
                : null;
    }

    private static @NotNull List<String> enumValues(@Nullable JsonObject property) {
        if (property == null || !property.has("enum")) {
            return List.of();
        }

        final JsonArray values = property.getAsJsonArray("enum");
        final List<String> result = new ArrayList<>(values.size());

        for (final JsonElement value : values) {
            if (value.isJsonPrimitive()) {
                result.add(value.getAsString());
            }
        }

        return result;
    }

    private static @NotNull List<String> arrayValues(@NotNull JsonObject object, @NotNull String name) {
        final JsonArray values = object.getAsJsonArray(name);
        final List<String> result = new ArrayList<>(values.size());

        for (final JsonElement value : values) {
            if (value.isJsonPrimitive()) {
                result.add(value.getAsString());
            }
        }

        return result;
    }
}
