package com.firebreak.archfixtures.app.app.config;

import org.springframework.stereotype.Controller;

/** Violates: a controller in app outside stream and web. No mapped methods, so it is harmless if scanned. */
@Controller
public class ProductController {}
