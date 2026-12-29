package ru.arc.origin

/** The witness in one story gets the next turn. Citizens owns two routes, not ten standing bodies. */
internal enum class BankVisitor(val cycle: String, slot: Artisan) {
    PASSBOOK("passbook", Artisan.ZINAIDA),
    TICKET("ticket", Artisan.TAISIYA),
    MINER("miner", Artisan.ZINAIDA),
    FISH("fish", Artisan.TAISIYA),
    BRIDE("bride", Artisan.ZINAIDA),
    COURIER("courier", Artisan.TAISIYA),
    FARMER("farmer", Artisan.ZINAIDA),
    GUARD("guard", Artisan.TAISIYA),
    PIRATE("pirate", Artisan.ZINAIDA),
    BAKER("baker", Artisan.TAISIYA);

    val actorId = slot.id
    val next: BankVisitor get() = entries[(ordinal + 1) % entries.size]

    companion object {
        private val byId = entries.associateBy { it.cycle }
        fun byCycle(id: String): BankVisitor? = byId[id]
    }
}
