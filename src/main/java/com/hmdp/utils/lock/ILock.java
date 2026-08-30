package com.hmdp.utils.lock;

public interface ILock {

    /**
     * 尝试获取锁
     * @param timeLimitSec 锁持续时间
     * @return true代表获取锁成功 flase表示获取锁失败
     */
    boolean tryLock(long timeLimitSec);

    /**
     * 释放锁
     */
    void releaseLock();

}
