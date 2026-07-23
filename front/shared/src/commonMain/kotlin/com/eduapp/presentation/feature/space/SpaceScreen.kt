package com.eduapp.presentation.feature.space

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpaceScreen(state: SpaceState, onIntent: (SpaceIntent) -> Unit) {
    if (state.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("学习空间", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        if (state.currentSpace != null) {
            item {
                Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(20.dp)) {
                        Text("当前空间", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(state.currentSpace.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        state.currentSpace.goal?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("全部空间", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextButton(onClick = { onIntent(SpaceIntent.ShowCreateDialog) }) { Text("+ 新建") }
            }
        }

        items(state.spaces) { space ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onIntent(SpaceIntent.SelectSpace(space.id)) },
                shape = RoundedCornerShape(12.dp),
                colors = if (space.id == state.currentSpace?.id)
                    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                else CardDefaults.cardColors(),
            ) {
                Row(Modifier.padding(16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(space.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        space.templateType?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (space.id == state.currentSpace?.id) {
                        Text("当前", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    } else {
                        TextButton(onClick = { onIntent(SpaceIntent.SelectSpace(space.id)) }) { Text("激活") }
                    }
                }
            }
        }

        state.error?.let {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(it, Modifier.padding(16.dp))
                }
            }
        }
    }

    // Create Dialog
    if (state.showCreateDialog) {
        AlertDialog(
            onDismissRequest = { onIntent(SpaceIntent.DismissCreateDialog) },
            title = { Text("新建学习空间") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(state.newSpaceName, { onIntent(SpaceIntent.SetNewName(it)) }, label = { Text("名称") }, singleLine = true)
                    OutlinedTextField(state.newSpaceGoal, { onIntent(SpaceIntent.SetNewGoal(it)) }, label = { Text("目标") }, singleLine = true)
                    OutlinedTextField(state.newSpaceExamDate, { onIntent(SpaceIntent.SetNewExamDate(it)) }, label = { Text("考试日期 YYYY-MM-DD") }, singleLine = true)
                }
            },
            confirmButton = { Button(onClick = { onIntent(SpaceIntent.CreateSpace) }, enabled = !state.isCreating) { Text("创建") } },
            dismissButton = { TextButton(onClick = { onIntent(SpaceIntent.DismissCreateDialog) }) { Text("取消") } },
        )
    }
}
