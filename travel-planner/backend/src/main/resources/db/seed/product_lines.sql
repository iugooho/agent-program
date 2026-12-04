INSERT INTO product_line (code, title, origin, cities, days, price, highlights, status, audit_log, update_by) VALUES
('YN-5D4N-001', '云南经典环线：昆明大理丽江5天4晚', '成都', '昆明,大理,丽江', 5, 4280.00, '昆明落地转大理，洱海环线+大理古城慢游，动车进丽江看玉龙雪山，回程昆明；全程动车衔接，每天2个主景点', 'online', '首次上架：线路库模版', 'admin'),
('CD-XA-4D3N-002', '西安亲子四日：兵马俑城墙回民街', '成都', '西安', 4, 2680.00, '高铁往返4小时，兵马俑+华清宫一日，城墙骑行与回民街美食半日，陕西历史博物馆需提前预约，节奏按亲子放缓', 'online', '首次上架：线路库模版', 'admin'),
('CX-6D5N-003', '川西小环线自驾：四姑娘山丹巴新都桥6天', '成都', '四姑娘山,丹巴,新都桥', 6, 5980.00, '翻巴朗山进四姑娘山，丹巴藏寨住一晚，新都桥拍光影，返程走折多山；海拔爬升分两天，含自驾车辆与保险', 'online', '首次上架：线路库模版', 'admin'),
('SC-CQ-GZ-8D7N-004', '川渝黔连线8天：成都重庆贵阳', '成都', '成都,重庆,贵阳', 8, 6880.00, '成都市区2天+重庆主城2天（洪崖洞/磁器口）+贵阳黄果树与青岩古镇，高铁串联，适合长假一次走三省', 'online', '首次上架：线路库模版', 'admin'),
('JZH-4D3N-005', '江浙沪寻味4天3晚：上海苏州杭州', '上海', '上海,苏州,杭州', 4, 3280.00, '上海城市漫步与苏州园林各一天，杭州西湖+龙井茶山半天，城际高铁均在1小时内，以吃和逛为主、景点密度低', 'online', '首次上架：线路库模版', 'admin'),
('DL-5D4N-006', '大理深度慢游5天4晚：环洱海东西线', '大理', '大理', 5, 2980.00, '环海西线（喜洲/海舌/才村）与东线（双廊/小普陀/挖色）分两天，苍山感通索道半天，古城与沙溪各留半日，全程不赶路', 'online', '首次上架：线路库模版', 'admin')
ON DUPLICATE KEY UPDATE title=VALUES(title), origin=VALUES(origin), cities=VALUES(cities), days=VALUES(days), price=VALUES(price), highlights=VALUES(highlights), status=VALUES(status), audit_log=VALUES(audit_log), update_by=VALUES(update_by);
