package dev.bishnoi.forgelog.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.bishnoi.forgelog.core.domain.initials
import dev.bishnoi.forgelog.core.util.jsTrim
import dev.bishnoi.forgelog.mobile.LocalAppServices
import dev.bishnoi.forgelog.mobile.ui.FocusEffect
import dev.bishnoi.forgelog.mobile.ui.components.Card
import dev.bishnoi.forgelog.mobile.ui.components.ForgeText
import dev.bishnoi.forgelog.mobile.ui.components.Icon
import dev.bishnoi.forgelog.mobile.ui.components.IconName
import dev.bishnoi.forgelog.mobile.ui.components.IconVariant
import dev.bishnoi.forgelog.mobile.ui.components.borderTop
import dev.bishnoi.forgelog.mobile.ui.components.pressable
import dev.bishnoi.forgelog.mobile.ui.theme.ForgeTheme

/** Tab 'Profile'. Edit profile, settings, exercise library (browse mode), measurements. */
@Composable
fun ProfileScreen(
    onEditProfile: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenExerciseLibrary: () -> Unit,
    onOpenMeasurements: () -> Unit,
) {
    val c = ForgeTheme.colors
    val services = LocalAppServices.current
    val vm = viewModel { ProfileViewModel(services) }
    FocusEffect(vm) { vm.load() }
    // Switching tabs removes this screen without a blur event; keep the last edit.
    DisposableEffect(vm) { onDispose { vm.flushName() } }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        item(key = "header", contentType = "header") {
            ProfileHeader(vm, onEditProfile, onOpenSettings)
        }
        item(key = "bodyTitle", contentType = "bodyTitle") {
            ForgeText(
                text = "Body",
                color = c.fg,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            )
        }
        item(key = "body", contentType = "body") { BodyCard(vm.body) }
        item(key = "recordsTitle", contentType = "sectionTitle") {
            ForgeText(
                text = "Personal Records",
                color = c.fg,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            )
        }
        if (vm.groups.isEmpty()) {
            item(key = "recordsEmpty", contentType = "empty") {
                ForgeText(
                    text = "No records yet. Complete a set to set a PR.",
                    color = c.sub,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 24.dp, start = 16.dp, end = 16.dp),
                )
            }
        } else {
            items(vm.groups, key = { it.exerciseId }, contentType = { "record" }) { group -> RecordCard(group) }
        }
        item(key = "library", contentType = "option") {
            OptionRow(
                icon = IconName.DUMBBELL,
                title = "Exercise Library",
                label = "Open exercise library",
                onClick = onOpenExerciseLibrary,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
        item(key = "measurements", contentType = "option") {
            OptionRow(
                icon = IconName.TAPE_MEASURE,
                title = "Measurements",
                label = "Open measurements",
                onClick = onOpenMeasurements,
                modifier = Modifier.padding(bottom = 32.dp),
            )
        }
    }
}

@Composable
private fun ProfileHeader(vm: ProfileViewModel, onEditProfile: () -> Unit, onOpenSettings: () -> Unit) {
    val c = ForgeTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).background(c.asoft, CircleShape), contentAlignment = Alignment.Center) {
            val name = vm.name
            if (jsTrim(name).isNotEmpty()) {
                ForgeText(text = initials(name), color = c.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            } else {
                Icon(IconName.ACCOUNT, size = 28.dp, variant = IconVariant.Accent)
            }
        }
        Box(Modifier.weight(1f)) {
            BorderedTextField(
                value = vm.name,
                onValueChange = vm::onNameChange,
                textStyle = TextStyle(color = c.fg, fontSize = 18.sp, fontWeight = FontWeight.Bold),
                contentDescription = "Profile display name",
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Your name",
                placeholderColor = c.sub,
                borderWidth = 0.dp,
                contentPadding = PaddingValues(0.dp),
                onFocusChange = { focused -> if (!focused) vm.saveName() },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).pressable(onClick = onEditProfile, label = "Edit profile"),
                contentAlignment = Alignment.Center,
            ) { Icon(IconName.PENCIL, size = 20.dp, variant = IconVariant.Sub) }
            Box(
                Modifier.size(32.dp).pressable(onClick = onOpenSettings, label = "Open settings"),
                contentAlignment = Alignment.Center,
            ) { Icon(IconName.COG, size = 22.dp, variant = IconVariant.Sub) }
        }
    }
}

@Composable
private fun BodyCard(body: BodyUi) {
    Card(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BodyRow("Sex", body.sex)
            BodyRow("Age", body.age)
            BodyRow("Height", body.height)
            BodyRow("Weight", body.weight)
        }
    }
}

@Composable
private fun BodyRow(label: String, value: String) {
    val c = ForgeTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ForgeText(text = label, color = c.sub, fontSize = 13.sp)
        ForgeText(text = value, color = c.fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun RecordCard(group: RecordGroupUi) {
    val c = ForgeTheme.colors
    Card(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
        ForgeText(
            text = group.name,
            color = c.fg,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        for (row in group.rows) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ForgeText(text = row.label, color = c.sub, fontSize = 13.sp)
                ForgeText(text = row.value, color = c.fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun OptionRow(
    icon: IconName,
    title: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = ForgeTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .borderTop(c.sep, 1.dp)
            .pressable(onClick = onClick, label = label)
            // RN `borderTopWidth: 1` adds a pixel on top of `padding: 16`.
            .padding(start = 16.dp, end = 16.dp, top = 17.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, size = 20.dp, variant = IconVariant.Sub)
        ForgeText(
            text = title,
            color = c.fg,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Icon(IconName.CHEVRON_RIGHT, size = 20.dp, variant = IconVariant.Sub)
    }
}
