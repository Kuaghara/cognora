package org.example.front.pages.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.model.UserProfile

@Composable
fun ProfilePage(
    user: UserProfile?,
    onLogin: () -> Unit,
    onLogout: () -> Unit
) {
    val nickname = user?.displayName?.ifBlank { null } ?: "游客"
    val avatarText = nickname.firstOrNull()?.toString() ?: "?"

    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    avatarText,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(nickname, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

            if (user == null) {
                Text("当前未登录，使用核心功能时会自动跳转登录。")
                Button(onClick = onLogin, modifier = Modifier.fillMaxWidth()) {
                    Text("登录 / 注册")
                }
            } else {
                Text("用户名：${user.username}")
                if (!user.grade.isNullOrBlank()) {
                    Text("年级：${user.grade}")
                }
                Text("用户ID：${user.userId}", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
                    Text("退出登录")
                }
            }
        }
    }
}
