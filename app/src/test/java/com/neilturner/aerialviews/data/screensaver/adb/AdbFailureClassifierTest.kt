package com.neilturner.aerialviews.data.screensaver.adb

import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

internal class AdbFailureClassifierTest {
    @Nested
    @DisplayName("needs approval")
    inner class NeedsApproval {
        @Test
        fun `classifies a pairing requirement`() {
            val result = classifyAdbFailure(AdbPairingRequiredException("pair first"))

            assertEquals(AdbAccessResult.NeedsApproval(ApprovalReason.PAIRING_REQUIRED), result)
        }

        @Test
        fun `classifies a prompt that is still waiting for an answer`() {
            val result = classifyAdbFailure(AdbApprovalPendingException("waiting"))

            assertEquals(AdbAccessResult.NeedsApproval(ApprovalReason.PROMPT_PENDING), result)
        }

        @Test
        fun `classifies a rejected key`() {
            val result = classifyAdbFailure(AdbAuthenticationFailedException())

            assertEquals(AdbAccessResult.NeedsApproval(ApprovalReason.KEY_REJECTED), result)
        }

        @Test
        fun `classifies a security exception`() {
            val result = classifyAdbFailure(SecurityException("denied"))

            assertEquals(AdbAccessResult.NeedsApproval(ApprovalReason.KEY_REJECTED), result)
        }
    }

    @Nested
    @DisplayName("unavailable")
    inner class Unavailable {
        @Test
        fun `classifies a refused socket as nothing listening`() {
            val error = ConnectException("refused")

            val result = classifyAdbFailure(error)

            assertEquals(
                AdbAccessResult.Unavailable(UnavailableReason.NO_LISTENER, error),
                result,
            )
        }

        @Test
        fun `classifies a socket timeout as nothing listening`() {
            val result = classifyAdbFailure(SocketTimeoutException("timed out"))

            assertEquals(UnavailableReason.NO_LISTENER, (result as AdbAccessResult.Unavailable).reason)
        }

        @Test
        fun `classifies a shell that did not round trip`() {
            val result = classifyAdbFailure(AdbShellUnusableException("no shell"))

            assertEquals(
                UnavailableReason.SHELL_UNUSABLE,
                (result as AdbAccessResult.Unavailable).reason,
            )
        }

        @Test
        fun `falls back to unknown and keeps the original error`() {
            val error = IllegalStateException("something else")

            val result = classifyAdbFailure(error) as AdbAccessResult.Unavailable

            assertEquals(UnavailableReason.UNKNOWN, result.reason)
            assertSame(error, result.cause)
        }
    }

    @Nested
    @DisplayName("cause chain")
    inner class CauseChain {
        @Test
        fun `finds the explaining type behind a bare IOException`() {
            val error = IOException("wrapped", ConnectException("refused"))

            val result = classifyAdbFailure(error) as AdbAccessResult.Unavailable

            assertEquals(UnavailableReason.NO_LISTENER, result.reason)
        }

        @Test
        fun `prefers a pending prompt over a refused socket further down the chain`() {
            val error = IOException("wrapped", AdbApprovalPendingException("waiting"))

            val result = classifyAdbFailure(error)

            assertEquals(AdbAccessResult.NeedsApproval(ApprovalReason.PROMPT_PENDING), result)
        }

        @Test
        fun `does not loop forever on a cyclic cause chain`() {
            val first = IllegalStateException("first")
            val second = IllegalStateException("second", first)
            first.initCause(second)

            val result = classifyAdbFailure(first) as AdbAccessResult.Unavailable

            assertEquals(UnavailableReason.UNKNOWN, result.reason)
        }
    }
}
