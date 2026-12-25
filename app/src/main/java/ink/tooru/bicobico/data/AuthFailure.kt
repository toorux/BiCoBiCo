package ink.tooru.bicobico.data

import java.io.IOException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException

internal enum class AuthStage(val code: Int, val label: String) {
    SEND_SMS(0,"发码"),
    HUMAN_VERIFY(1,"人机验证"),
    PUBLIC_KEY(2,"公钥检查"),
    LOGIN_REQUEST(3,"生成登录请求"),
    LOGIN_RESPONSE(4,"登录返回"),
    ACCOUNT_CHECK(5,"账号校验"),
    ACCOUNT_SAVE(6,"保存账号");
}

internal enum class AuthKind(val code: Int, val label: String) {
    INVALID_CODE(0,"验证码错误"),
    VERIFICATION_REQUIRED(1,"需要进一步验证"),
    RESTRICTED(2,"请求受限"),
    RATE_LIMIT(3,"频率受限"),
    SERVICE(4,"服务错误"),
    NETWORK(5,"网络错误"),
    TIMEOUT(6,"超时"),
    DNS(7,"域名解析失败"),
    TLS(8,"安全连接失败"),
    KEY_FORMAT(9,"公钥格式无效"),
    KEY_STRENGTH(10,"公钥强度不兼容"),
    REQUEST(11,"请求生成失败"),
    RESPONSE(12,"响应无效"),
    INCOMPLETE(13,"授权不完整"),
    MISMATCH(14,"账号不匹配"),
    STORAGE(15,"保存失败"),
    STATE(16,"登录状态变化"),
    UNKNOWN(17,"未知错误"),
    REJECTED(18,"登录被拒绝");
}

internal class SmsKeyException(
    val kind: AuthKind,
    val actualBits: Int? = null,
    cause: Throwable? = null
) : Exception("SMS public key rejected",cause)

// Only fixed numeric stage/category/business-code fields cross the diagnostics boundary.
internal class AuthFailure(
    message: String,
    val stage: AuthStage,
    val kind: AuthKind,
    val businessCode: Int? = null,
    cause: Throwable? = null
) : ServiceError(message,businessCode ?: 0,cause,recoverable = false) {
    companion object {
        fun create(stage: AuthStage, kind: AuthKind, message: String,
                   businessCode: Int? = null, cause: Throwable? = null): AuthFailure {
            val failure = AuthFailure(message,stage,kind,businessCode,cause)
            Diagnostics.measure(Metric.AUTH,stage.code.toLong(),kind.code.toLong(),
                businessCode?.toLong() ?: -1L)
            return failure
        }

        fun wrap(stage: AuthStage, error: Throwable, message: String? = null): AuthFailure {
            if (error is AuthFailure) return error
            if (error is CancellationException) throw error
            val wire = error as? WireFailure
            val kind = if (error is EndpointWait && error.status !in setOf(-412,-352,412))
                AuthKind.RATE_LIMIT else kind(wire?.cause ?: error)
            val code = (error as? ServiceError)?.status?.takeIf { it != 0 }
            val detail = when {
                stage == AuthStage.HUMAN_VERIFY && error is EndpointWait ->
                    "安全验证注册受限，请 ${error.seconds} 秒后重试"
                stage == AuthStage.HUMAN_VERIFY && wire != null -> "安全验证注册连接失败，请重新获取验证码"
                stage == AuthStage.PUBLIC_KEY && error is EndpointWait ->
                    "获取短信登录公钥受限，验证码未提交。请 ${error.seconds} 秒后重试"
                stage == AuthStage.PUBLIC_KEY && wire != null ->
                    "获取短信登录公钥" + (if (kind == AuthKind.TIMEOUT) "超时" else "连接失败") +
                        "，验证码未提交。请稍后重试"
                stage != AuthStage.SEND_SMS && stage != AuthStage.LOGIN_RESPONSE -> null
                error is EndpointWait -> when {
                    error.status == -352 -> "需要安全验证，请 ${error.seconds} 秒后重试"
                    error.local && stage == AuthStage.LOGIN_RESPONSE -> "验证码未提交，请 ${error.seconds} 秒后重试"
                    else -> error.message
                }
                wire?.phase == WirePhase.CONNECT ->
                    (if (kind == AuthKind.TIMEOUT) "连接超时" else "连接失败") +
                        (if (stage == AuthStage.SEND_SMS) "，未发出验证码请求" else "，短信登录请求未发出，验证码未提交")
                wire != null && kind == AuthKind.TIMEOUT ->
                    (if (wire.phase == WirePhase.SEND) "发送超时，" else "等待响应超时，") + message(stage,kind)
                else -> null
            }
            return create(stage,kind,message ?: detail ?: message(stage,kind),code,error)
        }

        private fun kind(error: Throwable) = when (error) {
            is SmsKeyException -> error.kind
            is java.io.InterruptedIOException -> AuthKind.TIMEOUT
            is UnknownHostException -> AuthKind.DNS
            is SSLException -> AuthKind.TLS
            is IOException -> AuthKind.NETWORK
            is SignedOut -> AuthKind.REJECTED
            is ServiceError -> when (error.status) {
                1006 -> AuthKind.INVALID_CODE
                -105 -> AuthKind.VERIFICATION_REQUIRED
                429 -> AuthKind.RATE_LIMIT
                -412, -352, 412, 403, 451 -> AuthKind.RESTRICTED
                -101, 401 -> AuthKind.REJECTED
                in 500..599 -> AuthKind.SERVICE
                0 -> AuthKind.RESPONSE
                else -> AuthKind.REJECTED
            }
            else -> AuthKind.UNKNOWN
        }

        private fun message(stage: AuthStage, kind: AuthKind) = when (stage) {
            AuthStage.SEND_SMS -> when (kind) {
                AuthKind.NETWORK, AuthKind.TIMEOUT, AuthKind.SERVICE, AuthKind.RESPONSE, AuthKind.DNS, AuthKind.TLS ->
                    "验证码请求结果不明，请先查看短信，勿立即重试"
                AuthKind.RATE_LIMIT, AuthKind.RESTRICTED ->
                    "验证码请求受限，请稍后重试或使用扫码登录"
                else -> "获取验证码失败，请稍后重试或使用扫码登录"
            }
            AuthStage.HUMAN_VERIFY -> "安全验证注册失败，请重新获取验证码"
            AuthStage.PUBLIC_KEY -> when (kind) {
                AuthKind.KEY_STRENGTH ->
                    "当前短信登录公钥低于应用安全要求，验证码未提交。请使用扫码登录"
                AuthKind.KEY_FORMAT ->
                    "短信登录公钥格式无效，验证码未提交。请使用扫码登录"
                else -> "获取短信登录公钥失败，验证码未提交。请稍后重试或使用扫码登录"
            }
            AuthStage.LOGIN_REQUEST -> "生成短信登录请求失败，验证码未提交。请使用扫码登录"
            AuthStage.LOGIN_RESPONSE -> when (kind) {
                AuthKind.INVALID_CODE -> "短信验证码不正确，可更正后重试"
                AuthKind.NETWORK, AuthKind.TIMEOUT, AuthKind.SERVICE, AuthKind.RESPONSE, AuthKind.DNS, AuthKind.TLS ->
                    "登录请求结果不明，请先确认登录状态，勿重复提交"
                AuthKind.VERIFICATION_REQUIRED, AuthKind.RESTRICTED ->
                    "账号需要进一步验证，请使用扫码登录"
                else -> "短信登录未获批准，请确认验证码或使用扫码登录"
            }
            AuthStage.ACCOUNT_CHECK -> "账号信息校验失败，本次登录未保存。请重新登录或使用扫码登录"
            AuthStage.ACCOUNT_SAVE -> "登录凭据保存失败，本次登录未完成。请稍后重试或使用扫码登录"
        }
    }
}
