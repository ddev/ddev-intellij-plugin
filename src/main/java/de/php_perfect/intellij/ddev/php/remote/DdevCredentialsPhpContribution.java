package de.php_perfect.intellij.ddev.php.remote;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.remote.CredentialsType;
import com.intellij.remote.ext.CredentialsLanguageContribution;
import com.jetbrains.php.config.phpInfo.PhpInfo;
import com.jetbrains.php.settingsSummary.util.PhpCredentialsContribution;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsHolder;
import de.php_perfect.intellij.ddev.remote.DdevCredentialsType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class DdevCredentialsPhpContribution
        extends CredentialsLanguageContribution<PhpCredentialsContribution>
        implements PhpCredentialsContribution<DdevCredentialsHolder> {

    @Override
    public @NotNull CredentialsType<DdevCredentialsHolder> getType() {
        return DdevCredentialsType.getInstance();
    }

    @Override
    public @NotNull Class<PhpCredentialsContribution> getLanguageContributionClass() {
        return PhpCredentialsContribution.class;
    }

    @Override
    public @NotNull PhpCredentialsContribution<DdevCredentialsHolder> getLanguageContribution() {
        return this;
    }

    @Override
    public @NotNull String suggestName(@NotNull DdevCredentialsHolder credentials, @Nullable PhpInfo phpInfo) {
        final String projectName = credentials.getProjectName();
        if (!StringUtil.isEmpty(projectName)) {
            return projectName;
        }
        return DdevCredentialsType.NAME;
    }

    @Override
    public void collectSettings(@NotNull DdevCredentialsHolder credentials, @NotNull StringBuilder builder) {
        builder.append("DDEV Project: ").append(credentials.getProjectName()).append('\n');
        builder.append("Service: ").append(credentials.getServiceName()).append('\n');
    }

    @Override
    public @Nullable String validate(@Nullable Project project, @NotNull DdevCredentialsHolder credentials) {
        if (StringUtil.isEmptyOrSpaces(credentials.getProjectName())) {
            return DdevIntegrationBundle.message("remote.credentials.editor.projectName.required");
        }
        return null;
    }

    @Override
    public @NotNull String getConnectionPresentableName(@NotNull DdevCredentialsHolder credentials) {
        final String projectName = credentials.getProjectName();
        if (StringUtil.isEmpty(projectName)) {
            return DdevCredentialsType.NAME;
        }
        return "DDEV (" + projectName + ":" + credentials.getServiceName() + ")";
    }
}
