package de.php_perfect.intellij.ddev.remote;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.remote.CredentialsType;
import com.intellij.remote.ext.CredentialsEditor;
import com.intellij.remote.ext.CredentialsLanguageContribution;
import com.intellij.remote.ext.RemoteCredentialsHandler;
import com.intellij.remote.ui.BundleAccessor;
import com.intellij.remote.ui.CredentialsEditorProvider;
import com.intellij.remote.ui.RemoteSdkEditorForm;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevCredentialsType extends CredentialsType<DdevCredentialsHolder> implements CredentialsEditorProvider {
    public static final @NotNull String NAME = "DDEV";
    // NodeJsRemoteInterpreterType.isKnownRemoteReferenceName hardcodes a fixed prefix allowlist
    // that includes "dbst://", and PhpInterpretersSerializer.getSerializedHomePath truncates
    // remote interpreter home paths right after "://" when saving to .idea/php.xml.
    // Registering "dbst://" lets both PHP XML reload and Node.js resolution match cleanly
    // without colliding with Docker/SSH/Vagrant credentials types.
    public static final @NotNull String DDEV_PREFIX = "dbst://";
    public static final @NotNull Key<DdevCredentialsHolder> DDEV_CREDENTIALS = Key.create("DDEV_CREDENTIALS");

    public DdevCredentialsType() {
        super(NAME, DDEV_PREFIX);
    }

    public static @NotNull DdevCredentialsType getInstance() {
        final DdevCredentialsType instance = CredentialsType.EP_NAME.findExtension(DdevCredentialsType.class);
        if (instance == null) {
            throw new IllegalStateException("DdevCredentialsType extension is not registered");
        }
        return instance;
    }

    @Override
    public @NotNull Key<DdevCredentialsHolder> getCredentialsKey() {
        return DDEV_CREDENTIALS;
    }

    @Override
    public @NotNull RemoteCredentialsHandler getHandler(@NotNull DdevCredentialsHolder credentials) {
        return new DdevRemoteCredentialsHandler(credentials);
    }

    @Override
    public @NotNull DdevCredentialsHolder createCredentials() {
        return new DdevCredentialsHolder();
    }

    @Override
    public int getWeight() {
        return 100;
    }

    @Override
    public boolean isAvailable(@NotNull CredentialsLanguageContribution languageContribution) {
        return true;
    }

    @Override
    public @NotNull CredentialsEditor<DdevCredentialsHolder> createEditor(
            @Nullable Project project,
            @NotNull CredentialsLanguageContribution languageContribution,
            @NotNull RemoteSdkEditorForm editorForm
    ) {
        return new DdevCredentialsEditor(project);
    }

    @Override
    public @NotNull String getDefaultInterpreterPath(@NotNull BundleAccessor bundleAccessor) {
        return "php";
    }
}
