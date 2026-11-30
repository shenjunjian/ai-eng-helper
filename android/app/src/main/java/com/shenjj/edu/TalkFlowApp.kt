package com.shenjj.edu

import android.app.Application
import com.shenjj.edu.data.AppRepository
import com.shenjj.edu.data.DemoSeeder
import com.shenjj.edu.data.gateway.LocalPaymentGateway
import com.shenjj.edu.data.gateway.LocalPhoneAuthGateway
import com.shenjj.edu.data.local.TalkFlowDatabase
import com.shenjj.edu.service.WordDefinitionClient
import com.shenjj.edu.service.WordbookService

/**
 * 应用入口，兼作手动依赖注入容器：持有数据库与 Repository 单例。
 *
 * 上线时把 [LocalPhoneAuthGateway] / [LocalPaymentGateway] 换成线上实现即可，
 * 其余代码无需改动。
 */
class TalkFlowApp : Application() {

    val database: TalkFlowDatabase by lazy { TalkFlowDatabase.getInstance(this) }

    val repository: AppRepository by lazy {
        AppRepository(
            db = database,
            auth = LocalPhoneAuthGateway(),
            payment = LocalPaymentGateway(),
            seeder = DemoSeeder(this, database),
        )
    }

    /**
     * 全局「添加单词本」服务：字符串（单词或习惯短语）→ 单词本里的一条记录。
     *
     * 打散字幕遮罩与实时语音的 `add_word` 工具都调它，收录逻辑只此一处。
     */
    val wordbookService: WordbookService by lazy {
        WordbookService(repository, WordDefinitionClient())
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: TalkFlowApp
            private set
    }
}
