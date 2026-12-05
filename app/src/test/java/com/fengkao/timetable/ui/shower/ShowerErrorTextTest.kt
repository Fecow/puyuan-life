package com.fengkao.timetable.ui.shower

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 洗澡失败提示的翻译规则。
 *
 * 关键约束：网络层英文异常要变成能照着做的中文；服务端的中文业务错误一个字都不能改。
 */
class ShowerErrorTextTest {

    @Test
    fun connectionAbortBecomesActionable() {
        // 熄灯后校园网掐空闲连接时 Android 抛的就是这句
        assertEquals(
            "网络连接被断开，点重试",
            friendlyShowerError(SocketException("Software caused connection abort")),
        )
    }

    @Test
    fun unknownHostSuggestsCheckingNetwork() {
        assertEquals(
            "连不上洗澡服务，检查网络后点重试",
            friendlyShowerError(UnknownHostException("Unable to resolve host")),
        )
    }

    @Test
    fun connectExceptionIsNotShadowedBySocketException() {
        // ConnectException 是 SocketException 的子类，分支顺序写反就会落到「连接被断开」
        assertEquals(
            "连不上洗澡服务，检查网络后点重试",
            friendlyShowerError(ConnectException("Failed to connect to /10.0.0.1:443")),
        )
    }

    @Test
    fun timeoutSuggestsRetry() {
        assertEquals(
            "连接超时，点重试再拉一次",
            friendlyShowerError(SocketTimeoutException("timeout")),
        )
    }

    @Test
    fun chineseBusinessMessageIsKept() {
        // 服务端业务错误由 call() 用 IOException(message) 抛，不能被改写成网络提示
        assertEquals("余额不足", friendlyShowerError(IOException("余额不足")))
        assertEquals("洗澡账户登录已失效，请重新登录", friendlyShowerError(IOException("洗澡账户登录已失效，请重新登录")))
    }

    @Test
    fun otherEnglishNetworkTextIsNeutralised() {
        assertEquals(
            "网络连接不稳定，点重试",
            friendlyShowerError(IOException("unexpected end of stream")),
        )
        assertEquals(
            "网络连接不稳定，点重试",
            friendlyShowerError(IOException("Connection reset by peer")),
        )
    }

    @Test
    fun blankMessageFallsBack() {
        assertEquals("操作没成功，点重试", friendlyShowerError(IOException("")))
        assertEquals("操作没成功，点重试", friendlyShowerError(IOException()))
    }

    @Test
    fun unknownEnglishTextIsShownAsIs() {
        // 认不出来的英文就别乱翻译，至少保留原始信息方便排查
        assertEquals("weird failure", friendlyShowerError(IOException("weird failure")))
    }
}
