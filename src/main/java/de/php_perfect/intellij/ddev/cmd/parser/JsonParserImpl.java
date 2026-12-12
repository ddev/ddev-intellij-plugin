package de.php_perfect.intellij.ddev.cmd.parser;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Type;
import java.util.Scanner;

public final class JsonParserImpl implements JsonParser {

    private static final Gson GSON = new GsonBuilder()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create();

    @Override
    public <T> @NotNull T parse(final String json, final Type typeOfT) throws JsonParserException {
        final T result = parsePayload(json, typeOfT);
        if (result != null) {
            return result;
        }

        throw new JsonParserException("Could not parse the ddev describe output");
    }

    @Override
    public <T> @Nullable T parseNullable(final String json, final Type typeOfT) throws JsonParserException {
        return readPayload(json, typeOfT, false);
    }

    @Override
    public <T> @Nullable T parsePayload(String json, Type typeOfT) throws JsonParserException {
        return readPayload(json, typeOfT, true);
    }

    private static <T> @Nullable T readPayload(String json, Type type, boolean requireRaw) throws JsonParserException {
        boolean emptyResult = false;
        try (Scanner scanner = new Scanner(json)) {
            while (scanner.hasNextLine()) {
                final JsonObject line = GSON.fromJson(scanner.nextLine(), JsonObject.class);
                if (line == null || (requireRaw && !isResultLine(line))) {
                    continue;
                }
                final var raw = line.get("raw");
                if (raw != null && !raw.isJsonNull()) {
                    return GSON.fromJson(raw, type);
                }
                // Add-on listings can omit raw. A warning alone must never authorize project operations.
                emptyResult |= !requireRaw || raw != null;
            }
        } catch (JsonSyntaxException exception) {
            throw new JsonParserException("Encountered invalid JSON output", exception);
        }
        if (!emptyResult) {
            throw new JsonParserException("DDEV returned no result payload");
        }
        return null;
    }

    private static boolean isResultLine(JsonObject line) {
        final var level = line.get("level");
        return level == null || (level.isJsonPrimitive() && "info".equalsIgnoreCase(level.getAsString()));
    }
}
