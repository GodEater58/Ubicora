package com.officinastock.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// 4.31: permanent vs temporary HTTP errors of the enterprise sync client.
class Audit431EnterpriseClientTest {
    @Test fun permanentErrorsAreClientErrorsExceptRetryable() {
        listOf(400,401,403,404,409,413,422).forEach { assertTrue(it.toString(),EnterpriseHttp.isPermanent(it)) }
        listOf(408,429,500,502,503,504,200).forEach { assertFalse(it.toString(),EnterpriseHttp.isPermanent(it)) }
    }
}
