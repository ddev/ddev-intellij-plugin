package de.php_perfect.intellij.ddev.cmd.parser;

import com.intellij.openapi.application.ApplicationManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Type;

public interface JsonParser {
    <T> @NotNull T parse(final String json, final Type typeOfT) throws JsonParserException;

    <T> @Nullable T parseNullable(final String json, final Type typeOfT) throws JsonParserException;

    /** Require an explicit raw field, while accepting DDEV's explicit null for an empty list. */
    <T> @Nullable T parsePayload(String json, Type typeOfT) throws JsonParserException;

    static JsonParser getInstance() {
        return ApplicationManager.getApplication().getService(JsonParser.class);
    }
}
