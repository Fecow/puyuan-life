package com.fengkao.timetable.data.shower

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 支付宝小程序充值入口。
 *
 * 趣智校园**没有公开的充值下单接口**：充值走的是支付宝小程序里的原生支付（支卡通免密代扣），
 * 第三方客户端调不到。所以这里只做「跳到官方充值页，付完回来自动刷新余额」，
 * 不碰钱、不接支付 SDK。
 *
 * 深链只保留小程序 ID 和充值页路由：官方分享出来的链接会带上分享者的会话参数，
 * 那种链接不能硬编码进客户端。
 */
object ShowerRecharge {
    private const val QZXY_ALIPAY_RECHARGE =
        "alipays://platformapi/startapp?appId=2018090661238647&page=pages%2Frecharge%2Frecharge"

    private const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

    /** 唤起支付宝充值页。返回 false 表示没装支付宝或系统拒绝拉起，调用方应给出兜底提示。 */
    fun openAlipay(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(QZXY_ALIPAY_RECHARGE))
            .setPackage(ALIPAY_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
