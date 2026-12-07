package com.ashu.distributed_codevora.config_service;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class ConfigServiceHomeController {

	@GetMapping("/")
	String home() {
		return "redirect:/actuator/health";
	}
}
