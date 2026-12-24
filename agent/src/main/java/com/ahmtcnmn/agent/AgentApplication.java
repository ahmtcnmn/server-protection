package com.ahmtcnmn.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

import com.ahmtcnmn.agent.replay.ReplayCommand;

@SpringBootApplication
@EnableScheduling
public class AgentApplication {

	public static void main(String[] args) {
		// Replay modu (Madde 9) Spring'i hiç başlatmaz: Manager bağlantısı, ufw ve log izleyiciler yapı gereği kapalı
		if (ReplayCommand.requested(args)) {
			System.exit(ReplayCommand.run(args, System.out));
		}
		SpringApplication.run(AgentApplication.class, args);
	}

}
