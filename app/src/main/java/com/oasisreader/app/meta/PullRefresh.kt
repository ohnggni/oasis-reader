package com.oasisreader.app.meta

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** 132: pull down at the top of the list to ask the server again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullRefresh(refreshing: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize()) { content() } }  // as before: the 📁 line over the list
}
