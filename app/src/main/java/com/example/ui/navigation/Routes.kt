package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object RecordsRoute

@Serializable
data object BatchCenterRoute

@Serializable
data object BackupRoute

@Serializable
data object SettingsRoute

@Serializable
data class PersonDetailRoute(val personId: Long)

@Serializable
data class PersonEditorRoute(val personId: Long? = null)

@Serializable
data class PersonLandRecordsRoute(val personId: Long)

@Serializable
data class DocumentViewerRoute(
    val title: String,
    val relativePath: String,
    val mimeType: String,
)
