package org.example.front.model

// Compatibility shims for legacy UI code paths that still read old persona fields.
// Backend source-of-truth is assistantBio.
val SpaceAssistantPersona.tone: String
    get() = "鼓励型"

val SpaceAssistantPersona.responseStyle: String
    get() = "步骤清晰"

val SpaceAssistantPersona.proactivePlan: Boolean
    get() = true

