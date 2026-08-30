package com.hmdp;



import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.boot.test.context.SpringBootTest;

import javax.annotation.Resource;
import java.util.concurrent.TimeUnit;

@SpringBootTest
public class RedissonTest {
    @Resource
    private RedissonClient redissonClient;

    @Test
    public void testCreate() throws InterruptedException {
        RLock rLock = redissonClient.getLock("anyLock");
        boolean isLock = rLock.tryLock(1, 30, TimeUnit.SECONDS);
        if (isLock) {
            try {
                System.out.println("执行业务");
            }finally {
                rLock.unlock();
            }
        }
    }
}
