package com.eduapp.presentation.feature.placeholder

import androidx.compose.runtime.Composable

@Composable
fun HomePage(onNavigate: (String) -> Unit) = DestinationPage("首页", onNavigate)

@Composable
fun PhotoJudgePage(onNavigate: (String) -> Unit) = DestinationPage("拍题判题", onNavigate)

@Composable
fun RecitePage(onNavigate: (String) -> Unit) = DestinationPage("背诵检查", onNavigate)

@Composable
fun AssistantPage(onNavigate: (String) -> Unit) = DestinationPage("AI 助教", onNavigate)

@Composable
fun PlanPage(onNavigate: (String) -> Unit) = DestinationPage("学习计划", onNavigate)

@Composable
fun WrongBookPage(onNavigate: (String) -> Unit) = DestinationPage("错题本", onNavigate)

@Composable
fun ProfilePage(onNavigate: (String) -> Unit) = DestinationPage("个人中心", onNavigate)
