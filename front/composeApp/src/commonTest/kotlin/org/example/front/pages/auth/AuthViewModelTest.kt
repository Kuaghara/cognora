package org.example.front.pages.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AuthViewModelTest {

    @Test
    fun `login requires username and password`() {
        val state = AuthUiState(
            form = AuthFormState(username = " ", password = "")
        )

        assertEquals("用户名和密码不能为空", validateAuthForm(state))
    }

    @Test
    fun `register requires matching passwords`() {
        val state = AuthUiState(
            mode = AuthMode.Register,
            form = AuthFormState(
                username = "student",
                password = "pass1234",
                confirmPassword = "different"
            )
        )

        assertEquals("两次输入的密码不一致", validateAuthForm(state))
    }

    @Test
    fun `valid login has no validation error`() {
        val state = AuthUiState(
            form = AuthFormState(username = "student", password = "pass1234")
        )

        assertNull(validateAuthForm(state))
    }
}
