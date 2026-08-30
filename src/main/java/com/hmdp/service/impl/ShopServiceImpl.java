package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSON;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.RedisData;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {

    @Autowired
    private ShopMapper shopMapper;
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    private static final ExecutorService CACHE_BUILDER_EXECUTOR = Executors.newFixedThreadPool(10);

    private boolean tryLock(String key) {
        Boolean flag = stringRedisTemplate.opsForValue().setIfAbsent(key, "lock", 10, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(flag);
    }

    private void unlock(String key) {
        Boolean delete = stringRedisTemplate.delete(key);
    }


    @Override
    public Result queryById(Long id) {
        // 缓存穿透
        // Shop shop = queryWithPassThrough(id);

        // 缓存击穿
        Shop shop = queryWithMutex(id);

        if (shop == null) {
            return Result.fail("店铺不存在");
        }
        return Result.ok(shop);
    }

    // 缓存穿透
    private Shop queryWithPassThrough(Long id) {
        String key = RedisConstants.CACHE_SHOP_KEY + id;
        // 1 redis查询缓存
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        // 2 判断缓存是否存在
        if (StrUtil.isNotBlank(shopJson)) {
            // 存在直接返回
            Shop shop = JSONUtil.toBean(shopJson, Shop.class);
            return shop;
        }
        // 如果为空值则数据不存在直接返回
        if (shopJson != null) {
            return null;
        }
        // 3 不存在则根据id查询数据库
        Shop shop = shopMapper.selectById(id);
        // 3.1 判断在数据库是否存在
        if (shop == null) {
            // 写入空值
            stringRedisTemplate.opsForValue().set(key, "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
            // 不存在返回错误
            return null;
        }
        // 更新缓存并返回结果
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(shop), RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
        return shop;
    }

    // 缓存击穿
    public Shop queryWithMutex(Long id){
        String key = RedisConstants.CACHE_SHOP_KEY + id;
        String lockKey = RedisConstants.CACHE_SHOP_KEY + id + "_lock";
        // 1 查询缓存信息
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        // 1.1 查询到直接返回
        if (StrUtil.isNotBlank(shopJson)) {
            return JSONUtil.toBean(shopJson, Shop.class);
        }
        // 1.2 空值则店铺不存在 防穿透直接放回
        if (shopJson != null) {
            return null;
        }
        // 2 缓存中不存在则加锁
        boolean flag = tryLock(lockKey);
        // 2.1 别人已经加锁随机等待一段时间
        if (!flag) {
            // while (!flag) {
                try {
                    TimeUnit.MILLISECONDS.sleep(50);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
                flag = tryLock(lockKey);
            // }
            // unlock(lockKey);
            // shopJson = stringRedisTemplate.opsForValue().get(key);
            // return JSONUtil.toBean(shopJson, Shop.class);
            // 递归法
            queryWithMutex(id);
        }
        // 3 查询数据库
        Shop shop = shopMapper.selectById(id);
        if (shop == null) {
            // 写入空值
            stringRedisTemplate.opsForValue().set(key, "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
            // 不存在返回错误
            return null;
        }
        // 4 释放锁更新缓存并返回结果
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(shop), RedisConstants.CACHE_SHOP_TTL, TimeUnit.MINUTES);
        unlock(lockKey);
        return shop;
    }

    public void saveShop2Redis(Long id, Long expireTime) throws InterruptedException {
        // 1 查询店铺
        Shop shop = getById(id);
        Thread.sleep(200);
        // 2 封装redis数据
        RedisData redisData = new RedisData();
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(expireTime));
        redisData.setData(shop);
        // 3 写入redis
        String key = RedisConstants.CACHE_SHOP_KEY + id;
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }

    // 逻辑过期
    public Shop queryWithLogicalExpire(Long id) {
        String key = RedisConstants.CACHE_SHOP_KEY + id;
        // 1 redis查询缓存
        String shopJson = stringRedisTemplate.opsForValue().get(key);
        // 2 判断缓存是否存在
        if (StrUtil.isBlank(shopJson)) {
            // 不存在则不是热点信息直接返回
            return null;
        }
        // 3 存在则查看是否过期并反序列化
        RedisData redisData = JSONUtil.toBean(shopJson, RedisData.class);
        LocalDateTime expireTime = redisData.getExpireTime();
        JSONObject data = (JSONObject) redisData.getData();
        Shop shop = JSONUtil.toBean(data, Shop.class);
        // 3.1 未过期直接返回数据
        if (expireTime.isAfter(LocalDateTime.now())) {
            return shop;
        }
        // 4 过期则获取锁
        String lockKey = RedisConstants.LOCK_SHOP_KEY + id;
        boolean isLock = tryLock(lockKey);
        // 4.1 锁获取成功返回数据并
        if (isLock) {
            // 开启线程重建缓存
            CACHE_BUILDER_EXECUTOR.submit(() -> {
                try {
                    saveShop2Redis(id, 20L);
                }catch (Exception e){
                    throw new RuntimeException(e);
                }finally {
                    unlock(lockKey);
                }
            });
        }
        // 4.2 锁获取失败直接返回数据
        return shop;
    }

    @Override
    @Transactional
    public Result updateDuringId(Shop shop) {
        Long id = shop.getId();
        if (id == null) {
            return Result.fail("店铺id不能为空");
        }
        // 1 更新数据库
        shopMapper.updateById(shop);
        // 2 删除缓存
        stringRedisTemplate.delete(RedisConstants.CACHE_SHOP_KEY + id);

        return Result.ok();
    }


}
