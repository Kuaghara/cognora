@file:OptIn(ExperimentalForeignApi::class)

package org.example.front.core.auth

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.posix.memcpy

actual object PlatformSecureValueStore {
    private const val SERVICE = "org.example.zhijian.secure"

    actual fun read(key: String): String? = withKeyQuery(key) { query ->
        CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
        memScoped {
            val output = alloc<CFTypeRefVar>()
            when (val status = SecItemCopyMatching(query, output.ptr)) {
                errSecSuccess -> Unit
                errSecItemNotFound -> return@memScoped null
                else -> error("Unable to read Keychain item (status=$status)")
            }
            val value = output.value ?: return@memScoped null
            try {
                val data: CFDataRef = value.reinterpret()
                data.toByteArray().decodeToString()
            } finally {
                CFRelease(value)
            }
        }
    }

    actual fun write(key: String, value: String) {
        val data = value.encodeToByteArray().toCFData()
        val attributes = CFDictionaryCreateMutable(
            kCFAllocatorDefault,
            2.convert(),
            null,
            null,
        ) ?: error("Unable to create Keychain attributes")
        try {
            CFDictionaryAddValue(attributes, kSecValueData, data)
            CFDictionaryAddValue(
                attributes,
                kSecAttrAccessible,
                kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            )
            val status = withKeyQuery(key) { query ->
                SecItemUpdate(query, attributes)
            }
            if (status == errSecSuccess) return
            if (status != errSecItemNotFound) {
                error("Unable to update Keychain item (status=$status)")
            }

            val addStatus = withKeyQuery(key) { query ->
                CFDictionaryAddValue(query, kSecValueData, data)
                CFDictionaryAddValue(
                    query,
                    kSecAttrAccessible,
                    kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
                )
                SecItemAdd(query, null)
            }
            if (addStatus != errSecSuccess) {
                error("Unable to add Keychain item (status=$addStatus)")
            }
        } finally {
            CFRelease(attributes)
            CFRelease(data)
        }
    }

    actual fun remove(key: String) {
        val status = withKeyQuery(key) { query ->
            SecItemDelete(query)
        }
        if (status != errSecSuccess && status != errSecItemNotFound) {
            error("Unable to remove Keychain item (status=$status)")
        }
    }

    private inline fun <T> withKeyQuery(
        key: String,
        block: (CFDictionaryRef) -> T,
    ): T {
        val service = CFStringCreateWithCString(
            kCFAllocatorDefault,
            SERVICE,
            kCFStringEncodingUTF8,
        ) ?: error("Unable to create Keychain service name")
        val account = CFStringCreateWithCString(
            kCFAllocatorDefault,
            key,
            kCFStringEncodingUTF8,
        ) ?: run {
            CFRelease(service)
            error("Unable to create Keychain account name")
        }
        val query = CFDictionaryCreateMutable(
            kCFAllocatorDefault,
            3.convert(),
            null,
            null,
        ) ?: run {
            CFRelease(account)
            CFRelease(service)
            error("Unable to create Keychain query")
        }
        return try {
            CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionaryAddValue(query, kSecAttrService, service)
            CFDictionaryAddValue(query, kSecAttrAccount, account)
            block(query)
        } finally {
            CFRelease(query)
            CFRelease(account)
            CFRelease(service)
        }
    }
}

private fun ByteArray.toCFData(): CFDataRef {
    if (isEmpty()) {
        return CFDataCreate(kCFAllocatorDefault, null, 0)
            ?: error("Unable to create empty Keychain data")
    }
    return usePinned { pinned ->
        CFDataCreate(
            kCFAllocatorDefault,
            pinned.addressOf(0).reinterpret(),
            size.convert(),
        )
    } ?: error("Unable to create Keychain data")
}

private fun CFDataRef.toByteArray(): ByteArray {
    val size = CFDataGetLength(this).toInt()
    if (size == 0) return ByteArray(0)
    val source = CFDataGetBytePtr(this) ?: return ByteArray(0)
    return ByteArray(size).also { bytes ->
        bytes.usePinned { pinned ->
            memcpy(pinned.addressOf(0), source, size.convert())
        }
    }
}
