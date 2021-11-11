package org.telegram.messenger.forkgram

import org.telegram.messenger.AccountInstance
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tlgen.*;
import kotlin.math.min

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

    @JvmStatic
    fun fullChannel(
        currentAccount: Int,
        channelId: Long,
        finish: (TLGen_messages_ChatFull) -> Unit
    ) {
        if (channelId == 0L) {
            return
        }
        val accountInstance = AccountInstance.getInstance(currentAccount)
        val api = accountInstance.connectionsManager

        val req = TLMethod_channels_getFullChannel()
        req.channel = accountInstance.messagesController.getInputChannel(channelId)

        api.sendRequest(req) { response: TLObject?, msgErr: TLRPC.TL_error? ->
            if (response != null) {
                finish(response as TLGen_messages_ChatFull)
            }
        }
    }

    @JvmStatic
    fun searchAllMessages(
        currentAccount: Int,
        peer: TLGen_InputPeer,
        from: TLGen_InputPeer,
        step: (ArrayList<TLRPC.Message>) -> Unit,
        finish: () -> Unit
    ) {
        val api = AccountInstance.getInstance(currentAccount).connectionsManager

        val found = ArrayList<TLRPC.Message>()

        fun perform(offsetId: Int) {
            val req = TLMethod_messages_search()
            req.peer = peer
            req.from_id = from
            req.limit = 100
            req.offset_id = offsetId
            req.filter = TLGen_MessagesFilter_inputMessagesFilterEmpty()
            req.q = ""
            req.flags = (0 or 1)

            api.sendRequest(req) { msgResponse: TLObject?, msgErr: TLRPC.TL_error? ->
                val msgRes = msgResponse as? TLGen_messages_Messages
                    ?: TLGen_messages_Messages_messagesNotModified()

                if (msgRes.messages.isEmpty()) {
                    finish()
                    return@sendRequest
                }

                var newOffsetId = msgRes.messages[0].id
                for (message in msgRes.messages) {
                    found.add(message)
                    newOffsetId = min(newOffsetId, message.id)
                }
                step(found)
                found.clear()
                perform(newOffsetId)
            }
        }

        perform(0)
    }

}
