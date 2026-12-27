package cn.qiyuan.arena;

enum FlashVariant {
    FLASH, FLASH_TOURNAMENT, END_FLASH, SWAP;
    boolean isFlashLike(){return this!=SWAP;}
    boolean isFlashTournament(){return this==FLASH_TOURNAMENT;}
    boolean supportsFlashDifficultyVote(){return this==FLASH||this==END_FLASH;}
}
