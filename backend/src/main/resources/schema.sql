CREATE TABLE IF NOT EXISTS account (
 id BIGINT PRIMARY KEY AUTO_INCREMENT, name VARCHAR(32) NOT NULL UNIQUE, pass VARCHAR(128) NOT NULL
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS slot (
 day_key DATE NOT NULL, court INT NOT NULL, period_id INT NOT NULL,
 PRIMARY KEY(day_key,court,period_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS booking (
 id VARCHAR(36) PRIMARY KEY, uid BIGINT NOT NULL, day_key DATE NOT NULL, court INT NOT NULL,
 period_id INT NOT NULL, status ENUM('BOOK','WAIT','CANCEL','SKIP') NOT NULL,
 seq BIGINT NOT NULL AUTO_INCREMENT UNIQUE,
 active_flag TINYINT GENERATED ALWAYS AS (CASE WHEN status='BOOK' THEN 1 END) STORED,
 live_flag TINYINT GENERATED ALWAYS AS (CASE WHEN status IN ('WAIT','BOOK') THEN 1 END) STORED,
 UNIQUE KEY cap(day_key,court,period_id,active_flag),
 UNIQUE KEY user_time(uid,day_key,period_id,active_flag),
 UNIQUE KEY slot_join(uid,day_key,court,period_id,live_flag),
 INDEX queue_idx(day_key,court,period_id,status,seq),
 FOREIGN KEY(uid) REFERENCES account(id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS confirmation (
 token VARCHAR(36) PRIMARY KEY,uid BIGINT NOT NULL,day_key DATE NOT NULL,court INT NOT NULL,
 period_id INT NOT NULL,action VARCHAR(10) NOT NULL,target VARCHAR(36),expires TIMESTAMP NOT NULL,result_id VARCHAR(36),
 INDEX user_requests(uid,expires), FOREIGN KEY(uid) REFERENCES account(id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS dialog (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,uid BIGINT NOT NULL,question VARCHAR(350) NOT NULL,answer TEXT NOT NULL,
 created TIMESTAMP DEFAULT CURRENT_TIMESTAMP, INDEX by_user(uid,id), FOREIGN KEY(uid) REFERENCES account(id)
) ENGINE=InnoDB;
