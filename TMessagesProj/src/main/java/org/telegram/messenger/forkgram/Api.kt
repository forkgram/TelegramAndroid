package org.telegram.messenger.forkgram

import org.telegram.messenger.AccountInstance
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*;

object ForkApi {

    @JvmStatic
    fun tlrpcMessages(
        currentAccount: Int,
        messages: ArrayList<MessageObject>,
        finish: (ArrayList<TLRPC.Message>, TLRPC.TL_error?) -> Unit
    ) {
        if (messages.isEmpty()) {
            return
        }
        val accountInstance = AccountInstance.getInstance(currentAccount)
        val channelId = messages[0].channelId
        val api = accountInstance.connectionsManager
        if (channelId != 0L) {
            val req = TLMethod_channels_getMessages()
            req.channel =
                accountInstance.messagesController.getInputChannel(channelId)
            req.id = MessagesController.getInputMessages(ArrayList(messages.map { it.realId }))
            api.sendRequest(req) { msgResponse: TLObject?, msgErr: TLRPC.TL_error? ->
                val msgRes = msgResponse as? TLGen_messages_Messages
                    ?: TLGen_messages_Messages_messagesNotModified()
                finish(msgRes.messages, msgErr)
            }
        } else {
            val req = TLMethod_messages_getMessages()
            req.id = MessagesController.getInputMessages(ArrayList(messages.map { it.realId }))
            api.sendRequest(req) { msgResponse: TLObject?, msgErr: TLRPC.TL_error? ->
                val msgRes = msgResponse as? TLGen_messages_Messages
                    ?: TLGen_messages_Messages_messagesNotModified()
                finish(msgRes.messages, msgErr)
            }
        }
    }

}
