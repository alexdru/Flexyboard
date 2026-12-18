package com.flexyboard.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.unit.dp
import com.flexyboard.app.R
import com.flexyboard.app.ui.theme.Design
import com.flexyboard.app.ui.theme.isShortLandscape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsPage(
    title: String,
    back: (() -> Unit)? = null,
    tryTyping: (() -> Unit)? = null,
    keyboardTryout: Boolean = false,
    scrollContent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val compactEditor = keyboardTryout && shortLandscapeEditor()
    Scaffold(
        contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
        floatingActionButton = {
            if (tryTyping != null) {
                val label = stringResource(R.string.test_keyboard)
                ExtendedFloatingActionButton(
                    onClick = tryTyping,
                    modifier = Modifier.semantics { contentDescription = label },
                    icon = { Symbol(R.drawable.ic_typing) },
                    text = { Text(label) }
                )
            }
        },
        topBar = {
            if (!compactEditor) TopAppBar(
                title = {
                    Text(title, Modifier.semantics { heading() })
                },
                navigationIcon = {
                    if (back != null) {
                        IconButton(onClick = back) {
                            Symbol(R.drawable.ic_back, stringResource(R.string.action_back))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        containerColor = MaterialTheme.colorScheme.surface
    ) { padding ->
        val bottomInset = padding.calculateBottomPadding()
        val layoutDirection = LocalLayoutDirection.current
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .padding(
                    start = padding.calculateStartPadding(layoutDirection),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(layoutDirection),
                    bottom = if (scrollContent) 0.dp else bottomInset
                )
                .consumeWindowInsets(padding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                Modifier.then(if (maxWidth >= Design.readableWidth) Modifier.widthIn(max = Design.readableWidth) else Modifier)
                    .fillMaxWidth()
                    .then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier.fillMaxSize())
                    .padding(
                        start = Design.pageInset, end = Design.pageInset, top = if (compactEditor) 0.dp else 12.dp,
                        bottom = (if (scrollContent) bottomInset else 0.dp) + when {
                            compactEditor -> 0.dp
                            tryTyping != null -> Design.fabClearance
                            else -> Design.section
                        }
                    ),
                verticalArrangement = Arrangement.spacedBy(Design.section),
                content = content
            )
        }
    }
}

@Composable
internal fun shortLandscapeEditor(): Boolean = LocalConfiguration.current.isShortLandscape &&
    WindowInsets.ime.getBottom(LocalDensity.current) > 0

@Composable
internal fun Symbol(@DrawableRes icon: Int, label: String? = null, tint: Color = Color.Unspecified) {
    if (tint == Color.Unspecified) {
        Icon(painterResource(icon), label, modifier = Modifier.size(Design.icon))
    } else {
        Icon(painterResource(icon), label, modifier = Modifier.size(Design.icon), tint = tint)
    }
}

@Composable
internal fun PageHeading(title: String, description: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(Design.gap)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
        if (description != null) BodyNote(description)
    }
}

@Composable
internal fun Heading(title: String) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun BodyNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SettingGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title != null) Heading(title)
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = Design.tonalElevation
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
internal fun SettingSwitch(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    description: String? = null
) {
    ListItem(
        supportingContent = description?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange)
    ) { Text(title) }
}

@Composable
internal fun SectionLink(
    title: String,
    description: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    selected: Boolean = false
) {
    Surface(onClick = onClick, color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent) {
        ListItem(
            supportingContent = { Text(description) },
            leadingContent = { Symbol(icon, tint = MaterialTheme.colorScheme.primary) },
            trailingContent = { Symbol(R.drawable.ic_chevron) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.semantics { this.selected = selected }
        ) { Text(title) }
    }
}

@Composable
internal fun CheckRow(title: String, detail: String, good: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Symbol(if (good) R.drawable.ic_check else R.drawable.ic_circle,
            tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            AnimatedContent(detail, label = "status") { BodyNote(it) }
        }
    }
}
