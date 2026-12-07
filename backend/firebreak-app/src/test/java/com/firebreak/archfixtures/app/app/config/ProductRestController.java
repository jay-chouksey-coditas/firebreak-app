package com.firebreak.archfixtures.app.app.config;

import org.springframework.web.bind.annotation.RestController;

/** Violates: a REST controller in app outside stream and web. */
@RestController
public class ProductRestController {}
