package app.phalanx.phone

import app.phalanx.collaboration.SessionId
import app.phalanx.proposals.Draft
import app.phalanx.proposals.Offer

class Actions(
    val open: (Page) -> Unit = {},
    val back: () -> Unit = {},
    val chooseName: (String) -> Unit = {},
    val addPerson: (String) -> Unit = {},
    val addFound: (Card) -> Unit = {},
    val claimPayNym: () -> Unit = {},
    val follow: (String, Boolean) -> Unit = { _, _ -> },
    val useRelay: (String) -> Unit = {},
    val findServers: () -> Unit = {},
    val useDojo: (String) -> Unit = {},
    val listen: (Boolean) -> Unit = {},
    val createWallet: (String, Int, List<String>) -> Unit = { _, _, _ -> },
    val accept: (SessionId) -> Unit = {},
    val decline: (SessionId) -> Unit = {},
    val cancel: (SessionId) -> Unit = {},
    val confirmCode: (SessionId, String) -> Unit = { _, _ -> },
    val codeIsDifferent: (SessionId) -> Unit = {},
    val lookUp: (SessionId) -> Unit = {},
    val prepare: (SessionId, Draft) -> Unit = { _, _ -> },
    val propose: (SessionId, Offer) -> Unit = { _, _ -> },
    val approve: (SessionId, String) -> Unit = { _, _ -> },
    val refuse: (SessionId, String) -> Unit = { _, _ -> },
    val withdraw: (SessionId, String) -> Unit = { _, _ -> },
    val send: (SessionId, String) -> Unit = { _, _ -> },
    val forget: (SessionId, String) -> Unit = { _, _ -> },
    val delete: (SessionId) -> Unit = {},
    val share: (String) -> Unit = {},
    val acceptPhone: (SessionId, String, String) -> Unit = { _, _, _ -> },
    val makeBackup: (String?) -> Unit = {},
    val saveBackup: () -> Unit = {},
    val openBackup: () -> Unit = {},
    val restore: (String) -> Unit = {},
) {
    constructor(phone: Phone, share: (String) -> Unit, saveBackup: () -> Unit, openBackup: () -> Unit) : this(
        phone::open, phone::back, phone::chooseName, phone::addPerson, phone::addFound, phone::claimPayNym, phone::follow, phone::useRelay, phone::findServers, phone::useDojo, phone::listen,
        phone::createWallet, phone::accept, phone::decline, phone::cancel, phone::confirmCode, phone::codeIsDifferent, phone::lookUp,
        phone::prepare, phone::propose, phone::approve, phone::refuse, phone::withdraw, phone::send, phone::forget, phone::delete, share,
        phone::acceptPhone, phone::makeBackup, saveBackup, openBackup, phone::restore,
    )
}
