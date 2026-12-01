package com.example.globalminusone.screenassistant

import com.example.globalminusone.data.policy.EndpointUrlPolicy
import java.net.InetAddress
import java.net.URL

private const val INVALID_API_URL_MSG = "接口地址必须为有效的 http/https URL"
private const val PUBLIC_API_HTTPS_MSG = "为防止 API Key 明文泄露，公网接口仅支持 https://（仅本机或已解析局域网允许 http://）"

internal fun validateApiEndpointUrl(rawUrl: String): Result<URL> =
    EndpointUrlPolicy.validateSyntactic(rawUrl, INVALID_API_URL_MSG, PUBLIC_API_HTTPS_MSG)

internal fun validateApiEndpointForConnect(
    rawUrl: String,
    resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
): Result<URL> = EndpointUrlPolicy.validateForConnect(
    rawUrl = rawUrl,
    invalidUrlMessage = INVALID_API_URL_MSG,
    publicHttpsMessage = PUBLIC_API_HTTPS_MSG,
    resolver = resolver
)

internal fun isLoopbackOrPrivateHost(rawHost: String): Boolean =
    EndpointUrlPolicy.isLoopbackOrPrivateLiteral(rawHost)
