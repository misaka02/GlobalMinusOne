package com.example.globalminusone.system.customcard

import java.net.InetAddress
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal class PinnedSniSslSocketFactory(
    private val delegate: SSLSocketFactory,
    private val sniHost: String
) : SSLSocketFactory() {

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    override fun createSocket(): Socket = configureSni(delegate.createSocket())

    override fun createSocket(host: String, port: Int): Socket =
        configureSni(delegate.createSocket(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        configureSni(delegate.createSocket(host, port, localHost, localPort))

    override fun createSocket(address: InetAddress, port: Int): Socket =
        configureSni(delegate.createSocket(address, port))

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        configureSni(delegate.createSocket(address, port, localAddress, localPort))

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        configureSni(delegate.createSocket(s, sniHost, port, autoClose))

    private fun configureSni(socket: Socket): Socket {
        if (socket is SSLSocket) {
            val params = socket.sslParameters
            params.serverNames = listOf(SNIHostName(sniHost))
            socket.sslParameters = params
        }
        return socket
    }
}
