package com.trading.marketdataservice.service;

import com.trading.marketdataservice.dto.StockPrice;
import com.trading.marketdataservice.entity.Stock;
import com.trading.marketdataservice.repository.StockRepo;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
@Slf4j
@RequiredArgsConstructor
@Order(2)
public class MarketDataService implements CommandLineRunner {
    private final StockRepo stockRepo;
    private final Random random =new Random();
    private final RedisTemplate<String,Object> redisTemplate;
    private final SimpMessagingTemplate messagingTemplate;
    private final KafkaTemplate<String,Object> kafkaTemplate;

    private static final String PRICE_KEY_PREFIX ="stock:price:";
    private static final String PRICE_UPDATED_TOPIC="stock.price.updated";



    /**
     * ConcurrentHashMap - for thread safety
     */
    private final Map<String, StockPrice> stockPrices=new ConcurrentHashMap<>();

    /**
     * Initialize stock prices
     * @PostConstruct -> runs when context is ready
     */

    @Override
    public void run(String... args){
        log.info("Loading stock data...");

        List<Stock> stocks = stockRepo.findByActiveTrue();

        if(stocks.isEmpty()){
            log.warn("No active stocks found!!");
            return;
        }

        stocks.forEach(stock->{
            String symbol = stock.getSymbol().toUpperCase(Locale.ROOT);
            String redisKey = PRICE_KEY_PREFIX + symbol;

            Object cachedPrice = redisTemplate.opsForValue().get(redisKey);
            if (cachedPrice != null) {
                log.info("Redis returned type: {}", cachedPrice.getClass().getName());
            }

            StockPrice stockPrice;

            if (cachedPrice instanceof StockPrice savedPrice) {

                // Restore price from Redis
                stockPrice = savedPrice;

                log.info("Restored stock: {} at price {}",
                        symbol, stockPrice.getPrice());

            } else {

                // Initialize price from MySQL
                stockPrice = new StockPrice();
                stockPrice.setSymbol(stock.getSymbol());
                stockPrice.setCompanyName(stock.getCompanyName());
                stockPrice.setPrice(stock.getInitialPrice());
                stockPrice.setOpen(stock.getInitialPrice());
                stockPrice.setHigh(stock.getInitialPrice());
                stockPrice.setLow(stock.getInitialPrice());
                stockPrice.setChange(BigDecimal.ZERO);
                stockPrice.setChangePercent(BigDecimal.ZERO);
                stockPrice.setVolume(0L);
                stockPrice.setTimestamp(LocalDateTime.now());
            }
            stockPrices.put(symbol, stockPrice);

            log.info("Loaded stock: {} at {} ",symbol, stockPrice.getPrice());

        });

        log.info("Initialized {} stocks",stockPrices.size());
    }

    /**
     * Scheduled price update - every 2 seconds
     */
    @Scheduled(fixedRateString = "${market.price-update-interval}")
    public void updatePrices(){
        if(stockPrices.isEmpty()){
            log.warn("No stocks loaded");
            return;
        }

        stockPrices.forEach((symbol,currPrice)->{
            BigDecimal oldPrice = currPrice.getPrice();

            //+- 0.5 price movement
            double priceMovement = (random.nextDouble()-0.5)*0.5;

            BigDecimal priceChange = oldPrice.multiply(BigDecimal.valueOf(
                            priceMovement/100))
                    .setScale(2, RoundingMode.HALF_UP);

            BigDecimal newPrice = oldPrice
                    .add(priceChange)
                    .setScale(2,RoundingMode.HALF_UP);

            //Prevent -ve price
            if(newPrice.compareTo(BigDecimal.valueOf(1))<0){
                newPrice = BigDecimal.valueOf(1);
            }

            BigDecimal changeAmount = newPrice
                    .subtract(currPrice.getOpen())
                    .setScale(1,RoundingMode.HALF_UP);

            BigDecimal changePercent = changeAmount
                    .divide(currPrice.getOpen(),4,RoundingMode.HALF_UP)
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(2,RoundingMode.HALF_UP);

            //Update high and low
            BigDecimal newHigh = newPrice
                    .compareTo(currPrice.getHigh())>0
                    ? newPrice : currPrice.getHigh();

            BigDecimal newLow = newPrice
                    .compareTo(currPrice.getLow())<0
                    ? newPrice : currPrice.getLow();

            currPrice.setPrice(newPrice);
            currPrice.setChange(changeAmount);
            currPrice.setChangePercent(changePercent);
            currPrice.setHigh(newHigh);
            currPrice.setLow(newLow);
            currPrice.setTimestamp(LocalDateTime.now());

            //1. Cache in Redis
            redisTemplate.opsForValue().set(
                    PRICE_KEY_PREFIX+symbol,currPrice
            );

            //2. Broadcast via websocket to all clients
            messagingTemplate.convertAndSend(
                    "/topic/prices/"+symbol,currPrice
            );

            //3. Publish to kafka
            Map<String,Object> priceUpdatedEvent = new HashMap<>();
            priceUpdatedEvent.put("symbol",symbol);
            priceUpdatedEvent.put("price",newPrice);
            priceUpdatedEvent.put("timestamp",LocalDateTime.now().toString());

            kafkaTemplate.send(PRICE_UPDATED_TOPIC,symbol,priceUpdatedEvent);
        });

        log.debug("Prices updated for {} stocks",stockPrices.size());

    }

    /**
     * Get current price from Redis
     */
    public StockPrice getPrice(String symbol){
        Object cached = redisTemplate.opsForValue()
                .get(PRICE_KEY_PREFIX+symbol);

        if(cached !=null){
            return (StockPrice) cached;
        }

        //Fallback
        StockPrice price = stockPrices.get(
                symbol.toUpperCase(Locale.ROOT)
        );

        if(price==null){
            throw new RuntimeException("Stock not found: "+symbol);
        }
        return price;
    }

    /**
     * Get all active stock prices
     * @return
     */
    public List<StockPrice> getAllPrices(){
        return stockPrices.values().stream().toList();
    }

    /**
     * Get all stocks
     */
    public List<Stock> getAllStocks(){
        return stockRepo.findByActiveTrue();
    }

}
