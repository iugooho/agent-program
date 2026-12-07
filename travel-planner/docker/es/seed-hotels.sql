USE travel;
-- 演示酒店数据：hotels 表本轮之前一直是空表，导致酒店检索只能验证到 total=0。
-- 执行方式：mysql -u travel -p travel -e "source docker/es/seed-hotels.sql"
-- 注意：表里没有 facilities 列，硬件设施统一放 tags（JSON 数组）。
INSERT INTO hotels (name, city, location, price_per_night, score, tags, recommend_reason, booking_url, latitude, longitude, source_id, source_name)
VALUES
('西湖国宾馆', '杭州', '西湖区杨公堤18号', 1280.00, 4.80, '["近景区","含早餐","停车场"]', '紧邻西湖西岸，步行 5 分钟到花港观鱼', 'https://example.com/hotel/1', 30.2381000, 120.1342000, 'demo-hotel-1', '本地演示数据'),
('杭州湖滨银泰亚朵酒店', '杭州', '上城区延安路258号', 620.00, 4.60, '["近地铁","含早餐"]', '龙翔桥地铁站 200 米，去西湖步行 8 分钟', 'https://example.com/hotel/2', 30.2532000, 120.1618000, 'demo-hotel-2', '本地演示数据'),
('千岛湖洲际度假酒店', '杭州', '淳安县千岛湖镇环湖北路1号', 980.00, 4.70, '["亲子","含早餐","停车场","近景区"]', '湖畔亲子度假，含儿童乐园与无边泳池', 'https://example.com/hotel/3', 29.6047000, 119.0402000, 'demo-hotel-3', '本地演示数据');
